package api

import (
	"encoding/json"
	"net/http"
	"strings"

	"tokikey-server/internal/store"
	"tokikey-server/internal/tlsman"
)

type siteTLSView struct {
	Enabled    bool   `json:"enabled"`
	Addr       string `json:"addr"`
	Source     string `json:"source"`
	CertPath   string `json:"cert_path"`
	KeyPath    string `json:"key_path"`
	HasCertPEM bool   `json:"has_cert_pem"`
	HasKeyPEM  bool   `json:"has_key_pem"`
}

func (s *Server) sitePayload() map[string]any {
	cfg := s.Store.GetSiteSettings()
	port := s.ServicePort
	if port <= 0 {
		port = 18720
	}
	var tlsSt tlsman.Status
	if s.TLSManager != nil {
		tlsSt = s.TLSManager.Status()
	} else {
		_, p, _ := store.NormalizeTLSAddr(cfg.TLS.Addr)
		tlsSt = tlsman.Status{
			Enabled: cfg.TLS.Enabled,
			Running: false,
			Addr:    cfg.TLS.Addr,
			Port:    p,
			Source:  cfg.TLS.Source,
		}
	}
	return map[string]any{
		"http_port":            port,
		"public_url":           cfg.PublicURL,
		"disable_public_admin": cfg.DisablePublicAdmin,
		"trust_proxy_ip":       cfg.TrustProxyIP,
		"tls": siteTLSView{
			Enabled:    cfg.TLS.Enabled,
			Addr:       cfg.TLS.Addr,
			Source:     cfg.TLS.Source,
			CertPath:   cfg.TLS.CertPath,
			KeyPath:    cfg.TLS.KeyPath,
			HasCertPEM: cfg.TLS.CertPEM != "",
			HasKeyPEM:  cfg.TLS.KeyPEM != "",
		},
		"tls_status": tlsSt,
	}
}

func (s *Server) handleGetSite(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, s.sitePayload())
}

func (s *Server) handleUpdateSite(w http.ResponseWriter, r *http.Request) {
	var body struct {
		PublicURL          string `json:"public_url"`
		DisablePublicAdmin bool   `json:"disable_public_admin"`
		TrustProxyIP       bool   `json:"trust_proxy_ip"`
		TLS                struct {
			Enabled  bool   `json:"enabled"`
			Addr     string `json:"addr"`
			Source   string `json:"source"`
			CertPath string `json:"cert_path"`
			KeyPath  string `json:"key_path"`
			CertPEM  string `json:"cert_pem"`
			KeyPEM   string `json:"key_pem"`
		} `json:"tls"`
	}
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 2<<20)).Decode(&body); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "请求格式错误"})
		return
	}

	cur := s.Store.GetSiteSettings()
	pub, err := store.NormalizePublicURL(body.PublicURL)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	addr, _, err := store.NormalizeTLSAddr(body.TLS.Addr)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	src := strings.TrimSpace(body.TLS.Source)
	if src != "upload" {
		src = "path"
	}

	nextTLS := store.TLSConfig{
		Enabled:  body.TLS.Enabled,
		Addr:     addr,
		Source:   src,
		CertPath: strings.TrimSpace(body.TLS.CertPath),
		KeyPath:  strings.TrimSpace(body.TLS.KeyPath),
		CertPEM:  strings.TrimSpace(body.TLS.CertPEM),
		KeyPEM:   strings.TrimSpace(body.TLS.KeyPEM),
	}
	if nextTLS.CertPEM == "" {
		nextTLS.CertPEM = cur.TLS.CertPEM
	}
	if nextTLS.KeyPEM == "" {
		nextTLS.KeyPEM = cur.TLS.KeyPEM
	}

	if s.TLSManager != nil {
		if err := s.TLSManager.Apply(nextTLS); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
			return
		}
	} else if nextTLS.Enabled {
		if _, err := tlsman.LoadBundle(nextTLS); err != nil {
			writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
			return
		}
	}

	if _, err := s.Store.UpdateSiteSettings(store.SiteSettings{
		PublicURL:          pub,
		DisablePublicAdmin: body.DisablePublicAdmin,
		TrustProxyIP:       body.TrustProxyIP,
		TLS:                nextTLS,
	}); err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": err.Error()})
		return
	}
	sess, _ := s.getValidSession(r)
	s.recordAudit(r, "site_update", true, sess.Username, nextTLS.Addr, "更新了 HTTPS 与站点安全设置")
	writeJSON(w, http.StatusOK, s.sitePayload())
}

func (s *Server) handleReloadCert(w http.ResponseWriter, r *http.Request) {
	if s.TLSManager == nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "当前实例未挂载 TLS 管理器"})
		return
	}
	if err := s.TLSManager.ReloadNow(); err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": err.Error()})
		return
	}
	sess, _ := s.getValidSession(r)
	s.recordAudit(r, "site_update", true, sess.Username, "", "手动重新加载了 TLS 证书")
	writeJSON(w, http.StatusOK, s.sitePayload())
}
