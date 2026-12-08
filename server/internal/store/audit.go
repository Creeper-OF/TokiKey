package store

import (
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"time"
)

const (
	AuditRetentionDays = 7
	auditRetentionMs   = int64(AuditRetentionDays) * 24 * int64(time.Hour/time.Millisecond)
	maxAuditEntries    = 1500
)

type AuditEntry struct {
	ID        string `json:"id"`
	TimeMs    int64  `json:"time_ms"`
	Event     string `json:"event"` // login_ok | login_fail | sync_fail | register_ok | password_change | user_admin | site_update
	Success   bool   `json:"success"`
	IP        string `json:"ip"`
	Channel   string `json:"channel"` // fnos_desktop | lan_http | public_https
	Username  string `json:"username,omitempty"`
	Target    string `json:"target,omitempty"`
	Detail    string `json:"detail,omitempty"`
	UserAgent string `json:"user_agent,omitempty"`
}

func (s *Store) auditFilePath() string {
	if s.path == "" {
		return ""
	}
	return filepath.Join(filepath.Dir(s.path), "tokikey-audit.json")
}

func (s *Store) loadAuditsLocked() {
	p := s.auditFilePath()
	if p == "" {
		return
	}
	raw, err := os.ReadFile(p)
	if err != nil || len(raw) == 0 {
		return
	}
	var list []AuditEntry
	if err := json.Unmarshal(raw, &list); err != nil {
		return
	}
	s.audits = pruneAudits(list, time.Now().UTC().UnixMilli())
}

func pruneAudits(list []AuditEntry, nowMs int64) []AuditEntry {
	cutoff := nowMs - auditRetentionMs
	out := make([]AuditEntry, 0, len(list))
	for _, item := range list {
		if item.TimeMs >= cutoff {
			out = append(out, item)
		}
	}
	if len(out) > maxAuditEntries {
		out = out[len(out)-maxAuditEntries:]
	}
	return out
}

func (s *Store) saveAuditsLocked() {
	p := s.auditFilePath()
	if p == "" {
		return
	}
	_ = os.MkdirAll(filepath.Dir(p), 0o755)
	raw, err := json.Marshal(s.audits)
	if err != nil {
		return
	}
	tmp := p + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err == nil {
		_ = os.Rename(tmp, p)
	}
}

func truncateStr(s string, max int) string {
	s = strings.TrimSpace(s)
	if len(s) <= max {
		return s
	}
	return s[:max]
}

func (s *Store) RecordAudit(e AuditEntry) {
	now := time.Now().UTC().UnixMilli()
	if e.TimeMs <= 0 {
		e.TimeMs = now
	}
	if e.ID == "" {
		if hx, err := RandomHex(6); err == nil {
			e.ID = "aud_" + hx
		}
	}
	e.IP = truncateStr(e.IP, 64)
	e.Username = truncateStr(e.Username, 64)
	e.Target = truncateStr(e.Target, 64)
	e.Detail = truncateStr(e.Detail, 160)
	e.UserAgent = truncateStr(e.UserAgent, 180)

	s.auditMu.Lock()
	defer s.auditMu.Unlock()
	s.audits = append(s.audits, e)
	s.audits = pruneAudits(s.audits, now)
	s.saveAuditsLocked()
}

func (s *Store) ListAudits(filter, query string, limit int) ([]AuditEntry, int) {
	if limit <= 0 || limit > 500 {
		limit = 200
	}
	now := time.Now().UTC().UnixMilli()
	q := strings.ToLower(strings.TrimSpace(query))

	s.auditMu.Lock()
	s.audits = pruneAudits(s.audits, now)
	snapshot := make([]AuditEntry, len(s.audits))
	copy(snapshot, s.audits)
	s.auditMu.Unlock()

	total := len(snapshot)
	out := make([]AuditEntry, 0, min(limit, total))
	for i := len(snapshot) - 1; i >= 0; i-- {
		it := snapshot[i]
		switch filter {
		case "login":
			if it.Event != "login_ok" && it.Event != "register_ok" {
				continue
			}
		case "fail":
			if it.Success {
				continue
			}
		case "admin":
			if it.Event != "site_update" && it.Event != "user_admin" && it.Event != "password_change" {
				continue
			}
		}
		if q != "" {
			hay := strings.ToLower(it.IP + " " + it.Username + " " + it.Target + " " + it.Detail + " " + it.Channel)
			if !strings.Contains(hay, q) {
				continue
			}
		}
		out = append(out, it)
		if len(out) >= limit {
			break
		}
	}
	return out, total
}

func (s *Store) ClearAudits(operator, ip, channel string) {
	s.auditMu.Lock()
	s.audits = nil
	s.saveAuditsLocked()
	s.auditMu.Unlock()
	s.RecordAudit(AuditEntry{
		Event:    "user_admin",
		Success:  true,
		IP:       ip,
		Channel:  channel,
		Username: operator,
		Detail:   "清空了历史安全日志",
	})
}
