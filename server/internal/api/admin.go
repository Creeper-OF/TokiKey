package api

import (
	"encoding/json"
	"net/http"
	"net/url"
	"strings"
	"time"

	qrcode "github.com/skip2/go-qrcode"
	"tokikey-server/internal/store"
)

const sessionCookieName = "tokikey_admin_sid"

func (s *Server) createSession(w http.ResponseWriter, r *http.Request, username, role string) {
	sid, err := store.RandomHex(24)
	if err != nil {
		return
	}
	exp := time.Now().Add(24 * time.Hour)
	s.sessMu.Lock()
	s.sessions[sid] = adminSession{Username: username, Role: role, Expires: exp}
	s.sessMu.Unlock()

	secure := r != nil && (r.TLS != nil || strings.EqualFold(r.Header.Get("X-Forwarded-Proto"), "https"))
	http.SetCookie(w, &http.Cookie{
		Name:     sessionCookieName,
		Value:    sid,
		Path:     "/",
		HttpOnly: true,
		Secure:   secure,
		SameSite: http.SameSiteLaxMode,
		MaxAge:   86400,
	})
}

func (s *Server) invalidateUserSessions(username string) {
	s.sessMu.Lock()
	for sid, sess := range s.sessions {
		if sess.Username == username {
			delete(s.sessions, sid)
		}
	}
	s.sessMu.Unlock()
}

func (s *Server) getValidSession(r *http.Request) (adminSession, bool) {
	c, err := r.Cookie(sessionCookieName)
	if err != nil || c.Value == "" {
		return adminSession{}, false
	}
	s.sessMu.RLock()
	sess, ok := s.sessions[c.Value]
	s.sessMu.RUnlock()
	if !ok || time.Now().After(sess.Expires) {
		return adminSession{}, false
	}
	u, exists := s.Store.GetUser(sess.Username)
	if !exists || u.Disabled {
		return adminSession{}, false
	}
	sess.Role = u.Role
	return sess, true
}

func (s *Server) requireUserSession(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		if !s.Store.IsInitialized() {
			writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "服务尚未初始化"})
			return
		}
		if _, ok := s.getValidSession(r); !ok {
			writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "请先登录同步控制台"})
			return
		}
		next(w, r)
	}
}

func (s *Server) requireSuperAdmin(next http.HandlerFunc) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		sess, ok := s.getValidSession(r)
		if !s.Store.IsInitialized() || !ok {
			writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "请先登录同步控制台"})
			return
		}
		if sess.Role != "super_admin" {
			writeJSON(w, http.StatusForbidden, map[string]any{"error": "仅超级管理员可执行此操作"})
			return
		}
		next(w, r)
	}
}

func (s *Server) handleAdminStatus(w http.ResponseWriter, r *http.Request) {
	init := s.Store.IsInitialized()
	sess, authed := s.getValidSession(r)
	if !init {
		authed = false
	}
	// Never leak admin username, ports, public URL, or TLS topology to unauthenticated visitors.
	if !authed {
		writeJSON(w, http.StatusOK, map[string]any{
			"initialized":   init,
			"authenticated": false,
		})
		return
	}
	port := s.ServicePort
	if port <= 0 {
		port = 18720
	}
	siteCfg := s.Store.GetSiteSettings()
	tlsRunning := false
	tlsPort := 18721
	if s.TLSManager != nil {
		ts := s.TLSManager.Status()
		tlsRunning = ts.Running
		if ts.Port > 0 {
			tlsPort = ts.Port
		}
	} else if _, p, err := store.NormalizeTLSAddr(siteCfg.TLS.Addr); err == nil {
		tlsPort = p
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"initialized":          init,
		"authenticated":        true,
		"username":             sess.Username,
		"role":                 sess.Role,
		"version":              s.Version,
		"service_port":         port,
		"public_url":           siteCfg.PublicURL,
		"disable_public_admin": siteCfg.DisablePublicAdmin,
		"is_public_https":      s.isPublicHTTPSRequest(r),
		"tls_enabled":          siteCfg.TLS.Enabled,
		"tls_running":          tlsRunning,
		"tls_port":             tlsPort,
	})
}

func (s *Server) handleAdminSetup(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求格式错误"})
		return
	}
	uname := strings.TrimSpace(body.Username)
	sp, err := s.Store.SetupAdmin(uname, body.Password)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	s.createSession(w, r, uname, "super_admin")
	s.recordAudit(r, "login_ok", true, uname, "", "初始化超级管理员并登录")
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":            true,
		"default_space": sp,
	})
}

func (s *Server) handleAdminLogin(w http.ResponseWriter, r *http.Request) {
	ipKey := "login:ip:" + s.limiter.clientIP(r)
	if !s.limiter.AllowKey(ipKey) {
		s.recordAudit(r, "login_fail", false, "", "", "IP 触发登录限流拦截 (429)")
		writeJSON(w, http.StatusTooManyRequests, map[string]any{"error": "登录尝试过多，请 5 分钟后再试"})
		return
	}
	var body struct {
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求格式错误"})
		return
	}
	uname := strings.TrimSpace(body.Username)
	userKey := "login:user:" + strings.ToLower(uname)
	if uname != "" && !s.limiter.AllowKey(userKey) {
		s.recordAudit(r, "login_fail", false, uname, "", "目标账号触发登录限流拦截 (429)")
		writeJSON(w, http.StatusTooManyRequests, map[string]any{"error": "该账号登录尝试过多，请 10 分钟后再试"})
		return
	}
	u, ok := s.Store.VerifyUser(uname, body.Password)
	if !ok {
		s.limiter.RecordKeyFailure(ipKey, 15, 5*time.Minute)
		if uname != "" {
			s.limiter.RecordKeyFailure(userKey, 10, 10*time.Minute)
		}
		s.recordAudit(r, "login_fail", false, uname, "", "账号/密码错误或账号已禁用")
		writeJSON(w, http.StatusUnauthorized, map[string]any{"error": "账号、密码错误或账号已被禁用"})
		return
	}
	s.limiter.RecordKeySuccess(ipKey)
	s.limiter.RecordKeySuccess(userKey)
	s.createSession(w, r, u.Username, u.Role)
	s.recordAudit(r, "login_ok", true, u.Username, u.Role, "控制台登录成功")
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "username": u.Username, "role": u.Role})
}

func (s *Server) handleAdminLogout(w http.ResponseWriter, r *http.Request) {
	if c, err := r.Cookie(sessionCookieName); err == nil {
		s.sessMu.Lock()
		delete(s.sessions, c.Value)
		s.sessMu.Unlock()
	}
	http.SetCookie(w, &http.Cookie{Name: sessionCookieName, Value: "", Path: "/", MaxAge: -1, HttpOnly: true})
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleAdminListSpaces(w http.ResponseWriter, r *http.Request) {
	sess, _ := s.getValidSession(r)
	writeJSON(w, http.StatusOK, map[string]any{"spaces": s.Store.ListSpacesForUser(sess.Username, sess.Role)})
}

func (s *Server) handleAdminUpsertSpace(w http.ResponseWriter, r *http.Request) {
	sess, _ := s.getValidSession(r)
	var body struct {
		ID           string `json:"id"`
		Username     string `json:"username"`
		Password     string `json:"password"`
		ClearAccount bool   `json:"clear_account"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 8192)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求格式错误"})
		return
	}
	id := strings.TrimSpace(body.ID)
	if !spaceIDRe.MatchString(id) {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "空间 ID 需为 3-64 位字母、数字、_ 或 -"})
		return
	}
	sp, err := s.Store.CreateOrUpdateSpaceForUser(sess.Username, sess.Role, id, strings.TrimSpace(body.Username), body.Password, body.ClearAccount)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, sp)
}

func (s *Server) handleAdminRotateToken(w http.ResponseWriter, r *http.Request) {
	sess, _ := s.getValidSession(r)
	space := r.PathValue("space")
	if !s.Store.CanAccessSpace(space, sess.Username, sess.Role) {
		writeJSON(w, http.StatusForbidden, map[string]any{"error": "无权操作此空间"})
		return
	}
	sp, err := s.Store.RotateSpaceToken(space)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, sp)
}

func (s *Server) handleAdminDeleteSpace(w http.ResponseWriter, r *http.Request) {
	sess, _ := s.getValidSession(r)
	space := r.PathValue("space")
	if !s.Store.CanAccessSpace(space, sess.Username, sess.Role) {
		writeJSON(w, http.StatusForbidden, map[string]any{"error": "无权删除此空间"})
		return
	}
	if err := s.Store.DeleteSpace(space); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleAdminSnapshots(w http.ResponseWriter, r *http.Request) {
	sess, _ := s.getValidSession(r)
	space := r.PathValue("space")
	if !s.Store.CanAccessSpace(space, sess.Username, sess.Role) {
		writeJSON(w, http.StatusForbidden, map[string]any{"error": "无权查看此空间快照"})
		return
	}
	snaps, err := s.Store.ListSnapshots(space)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	hist, _ := s.Store.ListSyncHistory(space)
	writeJSON(w, http.StatusOK, map[string]any{
		"space":         space,
		"max_snapshots": 30,
		"snapshots":     snaps,
		"history":       hist,
	})
}

func (s *Server) handleAdminRollback(w http.ResponseWriter, r *http.Request) {
	sess, _ := s.getValidSession(r)
	space := r.PathValue("space")
	if !s.Store.CanAccessSpace(space, sess.Username, sess.Role) {
		writeJSON(w, http.StatusForbidden, map[string]any{"error": "无权回滚此空间"})
		return
	}
	var body struct {
		SnapshotID string `json:"snapshot_id"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求格式错误"})
		return
	}
	sp, err := s.Store.Rollback(space, strings.TrimSpace(body.SnapshotID))
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, sp)
}

func (s *Server) handleAdminPairQR(w http.ResponseWriter, r *http.Request) {
	sess, _ := s.getValidSession(r)
	space := r.PathValue("space")
	if !s.Store.CanAccessSpace(space, sess.Username, sess.Role) {
		http.Error(w, "forbidden", http.StatusForbidden)
		return
	}
	var target *store.SpaceSummary
	for _, sp := range s.Store.ListSpacesForUser(sess.Username, sess.Role) {
		if sp.ID == space {
			cp := sp
			target = &cp
			break
		}
	}
	if target == nil {
		http.Error(w, "space not found", http.StatusNotFound)
		return
	}

	serverURL := strings.TrimSpace(r.URL.Query().Get("server"))
	if serverURL == "" {
		serverURL = strings.TrimSpace(s.Store.GetSiteSettings().PublicURL)
	}
	if serverURL == "" {
		scheme := "http"
		if r.TLS != nil || strings.EqualFold(r.Header.Get("X-Forwarded-Proto"), "https") {
			scheme = "https"
		}
		serverURL = scheme + "://" + r.Host
	}
	authMode := r.URL.Query().Get("auth")
	q := url.Values{}
	q.Set("server", strings.TrimRight(serverURL, "/"))
	q.Set("space", target.ID)
	if authMode == "account" {
		q.Set("auth", "account")
		if target.Username != "" {
			q.Set("user", target.Username)
		} else if target.Owner != "" {
			q.Set("user", target.Owner)
		}
	} else {
		q.Set("auth", "token")
		q.Set("token", target.Token)
	}
	pairURI := "tokikey-sync://pair?" + q.Encode()

	if r.URL.Query().Get("format") == "uri" {
		writeJSON(w, http.StatusOK, map[string]any{"uri": pairURI})
		return
	}
	png, err := qrcode.Encode(pairURI, qrcode.Medium, 280)
	if err != nil {
		http.Error(w, "qr encode error", http.StatusInternalServerError)
		return
	}
	w.Header().Set("Content-Type", "image/png")
	w.Header().Set("Cache-Control", "no-store")
	_, _ = w.Write(png)
}
