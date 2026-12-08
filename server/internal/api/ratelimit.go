package api

import (
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"time"
)

const maxRateLimitBuckets = 10000

type failBucket struct {
	failures  int
	windowEnd time.Time
	blockedTo time.Time
}

// RateLimiter prevents brute-force password, invite & token guessing with zero external deps.
// By default it ignores spoofable X-Forwarded-For headers unless TOKIKEY_TRUST_PROXY=true.
type RateLimiter struct {
	TrustProxy   bool
	TrustProxyFn func() bool
	mu           sync.Mutex
	buckets      map[string]*failBucket
}

func NewRateLimiter() *RateLimiter {
	trust := strings.EqualFold(strings.TrimSpace(os.Getenv("TOKIKEY_TRUST_PROXY")), "true")
	return &RateLimiter{
		TrustProxy: trust,
		buckets:    make(map[string]*failBucket),
	}
}

func isPrivateRemoteHost(host string) bool {
	ip := net.ParseIP(host)
	if ip == nil {
		return false
	}
	return ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast()
}

func (rl *RateLimiter) clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil || host == "" {
		host = r.RemoteAddr
	}
	trust := rl != nil && (rl.TrustProxy || (rl.TrustProxyFn != nil && rl.TrustProxyFn()))
	if trust && isPrivateRemoteHost(host) {
		if xri := strings.TrimSpace(r.Header.Get("X-Real-IP")); xri != "" && net.ParseIP(xri) != nil {
			return xri
		}
		if xff := strings.TrimSpace(r.Header.Get("X-Forwarded-For")); xff != "" {
			if first, _, ok := strings.Cut(xff, ","); ok {
				first = strings.TrimSpace(first)
				if net.ParseIP(first) != nil {
					return first
				}
			} else if net.ParseIP(xff) != nil {
				return xff
			}
		}
	}
	return host
}

func (rl *RateLimiter) Allow(r *http.Request) bool {
	if rl == nil {
		return true
	}
	return rl.AllowKey("ip:" + rl.clientIP(r))
}

func (rl *RateLimiter) RecordFailure(r *http.Request) {
	if rl == nil {
		return
	}
	rl.RecordKeyFailure("ip:"+rl.clientIP(r), 15, 5*time.Minute)
}

func (rl *RateLimiter) RecordSuccess(r *http.Request) {
	if rl == nil {
		return
	}
	rl.RecordKeySuccess("ip:" + rl.clientIP(r))
}

func (rl *RateLimiter) AllowKey(key string) bool {
	if rl == nil || key == "" {
		return true
	}
	now := time.Now()
	rl.mu.Lock()
	defer rl.mu.Unlock()
	b, ok := rl.buckets[key]
	if !ok {
		return true
	}
	if now.Before(b.blockedTo) {
		return false
	}
	if now.After(b.windowEnd) {
		delete(rl.buckets, key)
	}
	return true
}

func (rl *RateLimiter) RecordKeyFailure(key string, limit int, blockDur time.Duration) {
	if rl == nil || key == "" {
		return
	}
	if limit <= 0 {
		limit = 15
	}
	if blockDur <= 0 {
		blockDur = 5 * time.Minute
	}
	now := time.Now()
	rl.mu.Lock()
	defer rl.mu.Unlock()
	if len(rl.buckets) >= maxRateLimitBuckets {
		for k, v := range rl.buckets {
			if now.After(v.windowEnd) && now.After(v.blockedTo) {
				delete(rl.buckets, k)
			}
		}
	}
	b, ok := rl.buckets[key]
	if !ok || now.After(b.windowEnd) {
		b = &failBucket{windowEnd: now.Add(5 * time.Minute)}
		rl.buckets[key] = b
	}
	b.failures++
	if b.failures >= limit {
		b.blockedTo = now.Add(blockDur)
	}
}

func (rl *RateLimiter) RecordKeySuccess(key string) {
	if rl == nil || key == "" {
		return
	}
	rl.mu.Lock()
	defer rl.mu.Unlock()
	delete(rl.buckets, key)
}
