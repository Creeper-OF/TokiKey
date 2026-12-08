package api

import (
	"encoding/json"
	"net/http"
	"strings"
	"time"
)

func (s *Server) handleInspectInvite(w http.ResponseWriter, r *http.Request) {
	invKey := "invite:ip:" + s.limiter.clientIP(r)
	if !s.limiter.AllowKey(invKey) {
		writeJSON(w, http.StatusTooManyRequests, map[string]any{"error": "请求过于频繁，请稍后再试"})
		return
	}
	if !s.Store.IsInitialized() {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "服务尚未初始化"})
		return
	}
	code := strings.TrimSpace(r.PathValue("code"))
	inv, err := s.Store.InspectInvite(code)
	if err != nil {
		s.limiter.RecordKeyFailure(invKey, 15, 5*time.Minute)
		writeJSON(w, http.StatusNotFound, map[string]any{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"valid":         true,
		"code":          inv.Code,
		"note":          inv.Note,
		"created_by":    inv.CreatedBy,
		"expires_at_ms": inv.ExpiresAtMs,
	})
}

func (s *Server) handleRegisterWithInvite(w http.ResponseWriter, r *http.Request) {
	invKey := "invite:ip:" + s.limiter.clientIP(r)
	if !s.limiter.AllowKey(invKey) {
		writeJSON(w, http.StatusTooManyRequests, map[string]any{"error": "操作过于频繁，请 5 分钟后再试"})
		return
	}
	if !s.Store.IsInitialized() {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "服务尚未初始化"})
		return
	}
	var body struct {
		Code     string `json:"code"`
		Username string `json:"username"`
		Password string `json:"password"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求格式错误"})
		return
	}
	user, sp, err := s.Store.RegisterWithInvite(strings.TrimSpace(body.Code), strings.TrimSpace(body.Username), body.Password)
	if err != nil {
		s.limiter.RecordKeyFailure(invKey, 15, 5*time.Minute)
		s.recordAudit(r, "login_fail", false, strings.TrimSpace(body.Username), "", "受邀注册失败："+err.Error())
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	s.limiter.RecordKeySuccess(invKey)
	s.createSession(w, r, user.Username, user.Role)
	s.recordAudit(r, "register_ok", true, user.Username, sp.ID, "通过邀请链接注册并登录")
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":            true,
		"user":          user,
		"default_space": sp,
	})
}

func (s *Server) handleChangeOwnPassword(w http.ResponseWriter, r *http.Request) {
	sess, _ := s.getValidSession(r)
	var body struct {
		OldPassword string `json:"old_password"`
		NewPassword string `json:"new_password"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求格式错误"})
		return
	}
	if err := s.Store.ChangeOwnPassword(sess.Username, body.OldPassword, body.NewPassword); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	s.invalidateUserSessions(sess.Username)
	s.createSession(w, r, sess.Username, sess.Role)
	s.recordAudit(r, "password_change", true, sess.Username, "", "修改了登录密码并吊销其他会话")
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleListUsers(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"users": s.Store.ListUsers()})
}

func (s *Server) handleToggleUser(w http.ResponseWriter, r *http.Request) {
	user := strings.TrimSpace(r.PathValue("user"))
	var body struct {
		Disabled bool `json:"disabled"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 2048)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求格式错误"})
		return
	}
	if err := s.Store.SetUserDisabled(user, body.Disabled); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	if body.Disabled {
		s.invalidateUserSessions(user)
	}
	sess, _ := s.getValidSession(r)
	act := "启用了用户"
	if body.Disabled {
		act = "禁用了用户"
	}
	s.recordAudit(r, "user_admin", true, sess.Username, user, act)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleResetUserPassword(w http.ResponseWriter, r *http.Request) {
	user := strings.TrimSpace(r.PathValue("user"))
	var body struct {
		NewPassword string `json:"new_password"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 2048)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求格式错误"})
		return
	}
	if err := s.Store.ResetUserPassword(user, body.NewPassword); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	s.invalidateUserSessions(user)
	sess, _ := s.getValidSession(r)
	s.recordAudit(r, "password_change", true, sess.Username, user, "重置了用户密码")
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleDeleteUser(w http.ResponseWriter, r *http.Request) {
	user := strings.TrimSpace(r.PathValue("user"))
	delSpaces := r.URL.Query().Get("delete_spaces") == "true"
	if err := s.Store.DeleteUser(user, delSpaces); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	s.invalidateUserSessions(user)
	sess, _ := s.getValidSession(r)
	s.recordAudit(r, "user_admin", true, sess.Username, user, "删除了用户账号")
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleListInvites(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"invites": s.Store.ListInvites()})
}

func (s *Server) handleCreateInvite(w http.ResponseWriter, r *http.Request) {
	sess, _ := s.getValidSession(r)
	var body struct {
		Note     string `json:"note"`
		TTLHours int    `json:"ttl_hours"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 4096)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求格式错误"})
		return
	}
	inv, err := s.Store.CreateInvite(sess.Username, body.Note, body.TTLHours)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, inv)
}

func (s *Server) handleRevokeInvite(w http.ResponseWriter, r *http.Request) {
	code := strings.TrimSpace(r.PathValue("code"))
	if err := s.Store.RevokeInvite(code); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}
