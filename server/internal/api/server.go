package api

import (
	"embed"
	"encoding/json"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"tokikey-server/internal/store"
	"tokikey-server/internal/tlsman"
)

//go:embed web/index.html web/logo.png
var webFS embed.FS

const maxBodyBytes = 8 << 20 // 8 MiB

var spaceIDRe = regexp.MustCompile(`^[a-zA-Z0-9_-]{3,64}$`)

type adminSession struct {
	Username string
	Role     string
	Expires  time.Time
}

type Server struct {
	Store        *store.Store
	Token        string
	Version      string
	ServicePort  int
	TLSManager   *tlsman.Manager
	UpdateAPIURL string

	limiter  *RateLimiter
	sessMu   sync.RWMutex
	sessions map[string]adminSession
	initOnce sync.Once
}

type syncRequest struct {
	SinceRev      int64                `json:"since_rev"`
	DeviceName    string               `json:"device_name,omitempty"`
	ChangeSummary string               `json:"change_summary,omitempty"`
	Items         []store.SyncEnvelope `json:"items"`
}

func (s *Server) ensureInit() {
	s.initOnce.Do(func() {
		s.limiter = NewRateLimiter()
		s.limiter.TrustProxyFn = func() bool {
			return s.Store != nil && s.Store.GetSiteSettings().TrustProxyIP
		}
		s.sessions = make(map[string]adminSession)
	})
}

func (s *Server) Handler() http.Handler {
	s.ensureInit()
	mux := http.NewServeMux()

	// Embedded Web Console
	mux.HandleFunc("GET /", s.handleIndex)
	mux.HandleFunc("GET /logo.png", s.handleLogo)

	// Public Health & Clock Skew
	mux.HandleFunc("GET /api/v1/health", s.handleHealth)
	mux.HandleFunc("GET /api/v1/time", s.handleTime)

	// Client Sync Endpoints (Dual Auth: Bearer Token OR Basic Account/Password)
	mux.HandleFunc("GET /api/v1/spaces/{space}/status", s.requireSpaceAuth(s.handleSpaceStatus))
	mux.HandleFunc("GET /api/v1/spaces/{space}/items", s.requireSpaceAuth(s.handleGetItems))
	mux.HandleFunc("POST /api/v1/spaces/{space}/sync", s.requireSpaceAuth(s.handleSync))

	// Web Console Auth & Self-Service API
	mux.HandleFunc("GET /api/admin/status", s.handleAdminStatus)
	mux.HandleFunc("POST /api/admin/setup", s.handleAdminSetup)
	mux.HandleFunc("POST /api/admin/login", s.handleAdminLogin)
	mux.HandleFunc("POST /api/admin/logout", s.handleAdminLogout)
	mux.HandleFunc("GET /api/admin/invite/{code}", s.handleInspectInvite)
	mux.HandleFunc("POST /api/admin/register", s.handleRegisterWithInvite)
	mux.HandleFunc("POST /api/admin/change-password", s.requireUserSession(s.handleChangeOwnPassword))
	mux.HandleFunc("GET /api/admin/update-check", s.requireUserSession(s.handleUpdateCheck))

	// Space Management API (scoped by owner unless super_admin)
	mux.HandleFunc("GET /api/admin/spaces", s.requireUserSession(s.handleAdminListSpaces))
	mux.HandleFunc("POST /api/admin/spaces", s.requireUserSession(s.handleAdminUpsertSpace))
	mux.HandleFunc("POST /api/admin/spaces/{space}/rotate-token", s.requireUserSession(s.handleAdminRotateToken))
	mux.HandleFunc("DELETE /api/admin/spaces/{space}", s.requireUserSession(s.handleAdminDeleteSpace))
	mux.HandleFunc("GET /api/admin/spaces/{space}/snapshots", s.requireUserSession(s.handleAdminSnapshots))
	mux.HandleFunc("POST /api/admin/spaces/{space}/rollback", s.requireUserSession(s.handleAdminRollback))
	mux.HandleFunc("GET /api/admin/spaces/{space}/pair-qr", s.requireUserSession(s.handleAdminPairQR))

	// Super-Admin User & Invite Management API
	mux.HandleFunc("GET /api/admin/users", s.requireSuperAdmin(s.handleListUsers))
	mux.HandleFunc("POST /api/admin/users/{user}/toggle", s.requireSuperAdmin(s.handleToggleUser))
	mux.HandleFunc("POST /api/admin/users/{user}/reset-password", s.requireSuperAdmin(s.handleResetUserPassword))
	mux.HandleFunc("DELETE /api/admin/users/{user}", s.requireSuperAdmin(s.handleDeleteUser))
	mux.HandleFunc("GET /api/admin/invites", s.requireSuperAdmin(s.handleListInvites))
	mux.HandleFunc("POST /api/admin/invites", s.requireSuperAdmin(s.handleCreateInvite))
	mux.HandleFunc("DELETE /api/admin/invites/{code}", s.requireSuperAdmin(s.handleRevokeInvite))
	mux.HandleFunc("GET /api/admin/audit", s.requireSuperAdmin(s.handleListAudits))
	mux.HandleFunc("DELETE /api/admin/audit", s.requireSuperAdmin(s.handleClearAudits))

	// Super-Admin Site / HTTPS & NAS File Browser API (local / fnOS desktop only, blocked on public TLS)
	mux.HandleFunc("GET /api/admin/site", s.requireLocalAdminChannel(s.requireSuperAdmin(s.handleGetSite)))
	mux.HandleFunc("POST /api/admin/site", s.requireLocalAdminChannel(s.requireSuperAdmin(s.handleUpdateSite)))
	mux.HandleFunc("POST /api/admin/site/reload-cert", s.requireLocalAdminChannel(s.requireSuperAdmin(s.handleReloadCert)))
	mux.HandleFunc("GET /api/admin/fs", s.requireLocalAdminChannel(s.requireSuperAdmin(s.handleBrowseFS)))

	return withFnOSPrefix(s.withSecurityAndCORS(mux))
}

func isFnOSUnixRequest(r *http.Request) bool {
	if r == nil {
		return false
	}
	ra := strings.TrimSpace(r.RemoteAddr)
	return ra == "" || ra == "@"
}

func (s *Server) isPublicHTTPSRequest(r *http.Request) bool {
	if r == nil || isFnOSUnixRequest(r) {
		return false
	}
	if r.TLS != nil {
		return true
	}
	if s.Store != nil && s.Store.GetSiteSettings().TrustProxyIP {
		if strings.EqualFold(strings.TrimSpace(r.Header.Get("X-Forwarded-Proto")), "https") {
			return true
		}
	}
	return false
}

func (s *Server) requireLocalAdminChannel(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if s.isPublicHTTPSRequest(r) {
			writeJSON(w, http.StatusForbidden, map[string]any{"error": "为保护 NAS 安全，证书与目录管理仅允许通过飞牛桌面窗口或内网入口访问"})
			return
		}
		next(w, r)
	}
}

// withFnOSPrefix supports both root access (IP:18720 / reverse proxy) and fnOS desktop gateway (/app/tokikey/).
func withFnOSPrefix(next http.Handler) http.Handler {
	const prefix = "/app/tokikey"
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.URL.Path == prefix {
			target := prefix + "/"
			if r.URL.RawQuery != "" {
				target += "?" + r.URL.RawQuery
			}
			http.Redirect(w, r, target, http.StatusTemporaryRedirect)
			return
		}
		if strings.HasPrefix(r.URL.Path, prefix+"/") {
			r2 := r.Clone(r.Context())
			r2.URL.Path = strings.TrimPrefix(r.URL.Path, prefix)
			if r2.URL.Path == "" {
				r2.URL.Path = "/"
			}
			next.ServeHTTP(w, r2)
			return
		}
		next.ServeHTTP(w, r)
	})
}

func sameOriginHost(origin, host string) bool {
	if origin == "" {
		return true
	}
	u, err := strings.CutPrefix(origin, "https://")
	if !err {
		u, err = strings.CutPrefix(origin, "http://")
	}
	if !err {
		return false
	}
	if idx := strings.IndexByte(u, '/'); idx >= 0 {
		u = u[:idx]
	}
	return strings.EqualFold(u, host)
}

func isCrossSiteRequest(r *http.Request) bool {
	// Modern browsers send Sec-Fetch-Site (a forbidden header JS cannot forge),
	// which accurately detects same-origin even behind fnOS/Nginx proxies rewriting Host to localhost.
	if sfs := strings.ToLower(strings.TrimSpace(r.Header.Get("Sec-Fetch-Site"))); sfs != "" {
		return sfs == "cross-site"
	}
	orig := strings.TrimSpace(r.Header.Get("Origin"))
	if orig == "" {
		return false
	}
	if sameOriginHost(orig, r.Host) {
		return false
	}
	if xfh := strings.TrimSpace(r.Header.Get("X-Forwarded-Host")); xfh != "" {
		if first, _, ok := strings.Cut(xfh, ","); ok {
			xfh = strings.TrimSpace(first)
		}
		if sameOriginHost(orig, xfh) {
			return false
		}
	}
	return true
}

func (s *Server) withSecurityAndCORS(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Referrer-Policy", "no-referrer")
		if r.TLS != nil {
			w.Header().Set("Strict-Transport-Security", "max-age=15552000")
		}

		// Optional public hardening: hide Web Console & admin APIs completely on public HTTPS port
		if s.isPublicHTTPSRequest(r) && s.Store != nil && s.Store.GetSiteSettings().DisablePublicAdmin {
			if !strings.HasPrefix(r.URL.Path, "/api/v1/") {
				http.NotFound(w, r)
				return
			}
		}

		// Allow CORS only for client sync API (/api/v1/*), never for cookie-authenticated /api/admin/*
		if strings.HasPrefix(r.URL.Path, "/api/v1/") {
			w.Header().Set("Access-Control-Allow-Origin", "*")
			w.Header().Set("Access-Control-Allow-Headers", "Authorization, Content-Type")
			w.Header().Set("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS")
			if r.Method == http.MethodOptions {
				w.WriteHeader(http.StatusNoContent)
				return
			}
		} else if strings.HasPrefix(r.URL.Path, "/api/admin/") && (r.Method == http.MethodPost || r.Method == http.MethodDelete) {
			if isCrossSiteRequest(r) {
				writeJSON(w, http.StatusForbidden, map[string]any{"error": "跨站请求已被拒绝"})
				return
			}
		}

		next.ServeHTTP(w, r)
	})
}

func (s *Server) requireSpaceAuth(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		space := r.PathValue("space")
		if !spaceIDRe.MatchString(space) {
			writeJSON(w, http.StatusBadRequest, map[string]any{"error": "空间 ID 仅支持 3-64 位字母、数字、_ 或 -"})
			return
		}

		var bearer string
		auth := strings.TrimSpace(r.Header.Get("Authorization"))
		if strings.HasPrefix(auth, "Bearer ") {
			bearer = strings.TrimSpace(strings.TrimPrefix(auth, "Bearer "))
		}
		basicUser, basicPass, _ := r.BasicAuth()

		// A valid 192-bit space Bearer token is never collateral-blocked by gateway IP brute-force traffic.
		if bearer != "" && s.Store.AuthorizeSpace(space, bearer, "", "", s.Token) {
			next(w, r)
			return
		}

		ipKey := "sync:ip:" + s.limiter.clientIP(r)
		spaceKey := "sync:space:" + space
		if !s.limiter.AllowKey(ipKey) || !s.limiter.AllowKey(spaceKey) {
			s.recordAudit(r, "sync_fail", false, basicUser, space, "同步鉴权触发 429 限流拦截")
			writeJSON(w, http.StatusTooManyRequests, map[string]any{"error": "鉴权失败次数过多，请 5 分钟后再试"})
			return
		}

		if !s.Store.AuthorizeSpace(space, bearer, basicUser, basicPass, s.Token) {
			s.limiter.RecordKeyFailure(ipKey, 15, 5*time.Minute)
			s.limiter.RecordKeyFailure(spaceKey, 15, 5*time.Minute)
			mode := "Token"
			if basicUser != "" {
				mode = "账号密码"
			}
			s.recordAudit(r, "sync_fail", false, basicUser, space, "同步鉴权失败（"+mode+"无效）")
			writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "访问密钥或账号密码无效"})
			return
		}
		s.limiter.RecordKeySuccess(ipKey)
		s.limiter.RecordKeySuccess(spaceKey)
		next(w, r)
	}
}

func (s *Server) handleIndex(w http.ResponseWriter, r *http.Request) {
	if r.URL.Path != "/" {
		http.NotFound(w, r)
		return
	}
	data, err := webFS.ReadFile("web/index.html")
	if err != nil {
		http.Error(w, "web console missing", http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.Header().Set("X-Frame-Options", "SAMEORIGIN")
	w.Header().Set("X-Content-Type-Options", "nosniff")
	w.Header().Set("Content-Security-Policy", "default-src 'self'; img-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; frame-ancestors 'self'")
	_, _ = w.Write(data)
}

func (s *Server) handleLogo(w http.ResponseWriter, _ *http.Request) {
	data, err := webFS.ReadFile("web/logo.png")
	if err != nil {
		http.NotFound(w, nil)
		return
	}
	w.Header().Set("Content-Type", "image/png")
	w.Header().Set("Cache-Control", "public, max-age=86400")
	_, _ = w.Write(data)
}

func (s *Server) handleHealth(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":          true,
		"service":     "tokikey-server",
		"version":     s.Version,
		"initialized": s.Store.IsInitialized(),
	})
}

func (s *Server) handleTime(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"unix_ms": time.Now().UTC().UnixMilli(),
	})
}

func (s *Server) handleSpaceStatus(w http.ResponseWriter, r *http.Request) {
	space := r.PathValue("space")
	latest := s.Store.SpaceLatestRev(space)
	writeJSON(w, http.StatusOK, map[string]any{
		"space":      space,
		"latest_rev": latest,
		"server_ms":  time.Now().UTC().UnixMilli(),
	})
}

func (s *Server) handleGetItems(w http.ResponseWriter, r *http.Request) {
	space := r.PathValue("space")
	since := int64(0)
	if raw := r.URL.Query().Get("since"); raw != "" {
		v, err := strconv.ParseInt(raw, 10, 64)
		if err != nil || v < 0 {
			writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid since query parameter"})
			return
		}
		since = v
	}
	items, latest := s.Store.ListSince(space, since)
	writeJSON(w, http.StatusOK, map[string]any{
		"space":      space,
		"latest_rev": latest,
		"server_ms":  time.Now().UTC().UnixMilli(),
		"items":      items,
	})
}

func (s *Server) handleSync(w http.ResponseWriter, r *http.Request) {
	space := r.PathValue("space")
	r.Body = http.MaxBytesReader(w, r.Body, maxBodyBytes)
	var req syncRequest
	if err := json.NewDecoder(r.Body).Decode(&req); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "invalid json body"})
		return
	}
	if req.SinceRev < 0 {
		req.SinceRev = 0
	}
	accepted, items, latest, err := s.Store.SyncWithMeta(space, req.SinceRev, req.Items, req.DeviceName, req.ChangeSummary)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"space":      space,
		"accepted":   accepted,
		"latest_rev": latest,
		"server_ms":  time.Now().UTC().UnixMilli(),
		"items":      items,
	})
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}
