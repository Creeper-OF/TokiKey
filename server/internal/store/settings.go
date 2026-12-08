package store

import (
	"errors"
	"net"
	"net/url"
	"strconv"
	"strings"
)

type TLSConfig struct {
	Enabled  bool   `json:"enabled"`
	Addr     string `json:"addr"`
	Source   string `json:"source"` // "path" | "upload"
	CertPath string `json:"cert_path,omitempty"`
	KeyPath  string `json:"key_path,omitempty"`
	CertPEM  string `json:"cert_pem,omitempty"`
	KeyPEM   string `json:"key_pem,omitempty"`
}

type SiteSettings struct {
	PublicURL          string    `json:"public_url,omitempty"`
	DisablePublicAdmin bool      `json:"disable_public_admin,omitempty"`
	TrustProxyIP       bool      `json:"trust_proxy_ip,omitempty"`
	TLS                TLSConfig `json:"tls"`
}

func defaultSiteSettings() SiteSettings {
	return SiteSettings{
		TLS: TLSConfig{
			Enabled: false,
			Addr:    ":18721",
			Source:  "path",
		},
	}
}

func NormalizeTLSAddr(raw string) (string, int, error) {
	v := strings.TrimSpace(raw)
	if v == "" {
		v = ":18721"
	}
	if !strings.Contains(v, ":") {
		v = ":" + v
	}
	host, portStr, err := net.SplitHostPort(v)
	if err != nil {
		return "", 0, errors.New("HTTPS 监听地址格式无效，请填写如 :18721 或 0.0.0.0:18721")
	}
	p, err := strconv.Atoi(portStr)
	if err != nil || p < 1 || p > 65535 {
		return "", 0, errors.New("HTTPS 端口号必须在 1 - 65535 之间")
	}
	return net.JoinHostPort(host, strconv.Itoa(p)), p, nil
}

func NormalizePublicURL(raw string) (string, error) {
	v := strings.TrimSpace(raw)
	if v == "" {
		return "", nil
	}
	u, err := url.Parse(v)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return "", errors.New("对外访问地址必须以 http:// 或 https:// 开头并包含域名或 IP")
	}
	return strings.TrimRight(v, "/"), nil
}

func (s *Store) GetSiteSettings() SiteSettings {
	s.mu.RLock()
	defer s.mu.RUnlock()
	cfg := s.state.Settings
	if cfg.TLS.Addr == "" {
		cfg.TLS.Addr = ":18721"
	}
	if cfg.TLS.Source == "" {
		cfg.TLS.Source = "path"
	}
	return cfg
}

func (s *Store) UpdateSiteSettings(in SiteSettings) (SiteSettings, error) {
	pub, err := NormalizePublicURL(in.PublicURL)
	if err != nil {
		return SiteSettings{}, err
	}
	addr, _, err := NormalizeTLSAddr(in.TLS.Addr)
	if err != nil {
		return SiteSettings{}, err
	}
	src := strings.TrimSpace(in.TLS.Source)
	if src != "upload" {
		src = "path"
	}

	s.mu.Lock()
	defer s.mu.Unlock()

	next := SiteSettings{
		PublicURL:          pub,
		DisablePublicAdmin: in.DisablePublicAdmin,
		TrustProxyIP:       in.TrustProxyIP,
		TLS: TLSConfig{
			Enabled:  in.TLS.Enabled,
			Addr:     addr,
			Source:   src,
			CertPath: strings.TrimSpace(in.TLS.CertPath),
			KeyPath:  strings.TrimSpace(in.TLS.KeyPath),
			CertPEM:  strings.TrimSpace(in.TLS.CertPEM),
			KeyPEM:   strings.TrimSpace(in.TLS.KeyPEM),
		},
	}
	// Preserve previously saved uploaded PEMs if caller left them blank while editing other fields
	if next.TLS.CertPEM == "" {
		next.TLS.CertPEM = s.state.Settings.TLS.CertPEM
	}
	if next.TLS.KeyPEM == "" {
		next.TLS.KeyPEM = s.state.Settings.TLS.KeyPEM
	}

	s.state.Settings = next
	if err := s.saveLocked(); err != nil {
		return SiteSettings{}, err
	}
	return next, nil
}
