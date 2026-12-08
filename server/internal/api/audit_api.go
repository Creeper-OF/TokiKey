package api

import (
	"net"
	"net/http"
	"strconv"
	"strings"

	"tokikey-server/internal/store"
)

func (s *Server) requestChannelAndIP(r *http.Request) (channel, ip string) {
	rawIP := s.limiter.clientIP(r)
	if rawIP == "" || rawIP == "@" {
		return "fnos_desktop", "app.sock"
	}
	// If RemoteAddr has no host/IP (e.g. unix socket), mark as fnos_desktop
	if net.ParseIP(rawIP) == nil && !strings.Contains(rawIP, ".") && !strings.Contains(rawIP, ":") {
		return "fnos_desktop", "app.sock"
	}
	if s.isPublicHTTPSRequest(r) {
		return "public_https", rawIP
	}
	return "lan_http", rawIP
}

func (s *Server) recordAudit(r *http.Request, event string, success bool, username, target, detail string) {
	if s.Store == nil {
		return
	}
	ch, ip := s.requestChannelAndIP(r)
	ua := ""
	if r != nil {
		ua = r.UserAgent()
	}
	s.Store.RecordAudit(store.AuditEntry{
		Event:     event,
		Success:   success,
		IP:        ip,
		Channel:   ch,
		Username:  username,
		Target:    target,
		Detail:    detail,
		UserAgent: ua,
	})
}

func (s *Server) handleListAudits(w http.ResponseWriter, r *http.Request) {
	filter := strings.TrimSpace(r.URL.Query().Get("filter"))
	query := strings.TrimSpace(r.URL.Query().Get("q"))
	limit := 200
	if raw := r.URL.Query().Get("limit"); raw != "" {
		if v, err := strconv.Atoi(raw); err == nil && v > 0 {
			limit = v
		}
	}
	logs, total := s.Store.ListAudits(filter, query, limit)

	// Quick summary over returned/all recent 7-day entries
	allLogs, _ := s.Store.ListAudits("all", "", 500)
	loginOK, failCnt := 0, 0
	ips := make(map[string]bool)
	for _, it := range allLogs {
		if it.IP != "" {
			ips[it.IP] = true
		}
		if it.Event == "login_ok" || it.Event == "register_ok" {
			loginOK++
		}
		if !it.Success {
			failCnt++
		}
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"retention_days": store.AuditRetentionDays,
		"total":          total,
		"login_ok_count": loginOK,
		"fail_count":     failCnt,
		"unique_ips":     len(ips),
		"logs":           logs,
	})
}

func (s *Server) handleClearAudits(w http.ResponseWriter, r *http.Request) {
	sess, _ := s.getValidSession(r)
	ch, ip := s.requestChannelAndIP(r)
	s.Store.ClearAudits(sess.Username, ip, ch)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}
