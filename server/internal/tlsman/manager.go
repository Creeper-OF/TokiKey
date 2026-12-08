package tlsman

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"sync"
	"time"

	"tokikey-server/internal/store"
)

type Status struct {
	Enabled    bool      `json:"enabled"`
	Running    bool      `json:"running"`
	Addr       string    `json:"addr"`
	Port       int       `json:"port"`
	Source     string    `json:"source"`
	LoadedAtMs int64     `json:"loaded_at_ms,omitempty"`
	LastError  string    `json:"last_error,omitempty"`
	Cert       *CertInfo `json:"cert,omitempty"`
}

type Manager struct {
	handler      http.Handler
	statInterval time.Duration

	mu        sync.RWMutex
	cfg       store.TLSConfig
	bundle    *loadedBundle
	lastCheck time.Time
	srv       *http.Server
	listen    string
	port      int
	running   bool
	lastErr   string
}

func New(handler http.Handler) *Manager {
	return &Manager{
		handler:      handler,
		statInterval: 5 * time.Second,
	}
}

func (m *Manager) SetStatInterval(d time.Duration) {
	m.mu.Lock()
	m.statInterval = d
	m.mu.Unlock()
}

func (m *Manager) Apply(cfg store.TLSConfig) error {
	addr, port, err := store.NormalizeTLSAddr(cfg.Addr)
	if err != nil {
		return err
	}
	cfg.Addr = addr
	if cfg.Source != "upload" {
		cfg.Source = "path"
	}

	if !cfg.Enabled {
		m.stopServer()
		m.mu.Lock()
		m.cfg = cfg
		m.bundle = nil
		m.lastErr = ""
		m.port = port
		m.mu.Unlock()
		log.Printf("TokiKey HTTPS listener disabled")
		return nil
	}

	b, err := LoadBundle(cfg)
	if err != nil {
		m.mu.Lock()
		m.lastErr = err.Error()
		m.mu.Unlock()
		return err
	}

	m.mu.RLock()
	needRestart := !m.running || m.listen != addr || m.srv == nil
	m.mu.RUnlock()

	if !needRestart {
		m.mu.Lock()
		m.cfg = cfg
		m.bundle = b
		m.lastCheck = time.Now()
		m.lastErr = ""
		m.mu.Unlock()
		log.Printf("TokiKey HTTPS certificate hot-reloaded in-place on %s", addr)
		return nil
	}

	ln, err := net.Listen("tcp", addr)
	if err != nil {
		msg := fmt.Errorf("无法绑定 HTTPS 端口 %s: %v", addr, err)
		m.mu.Lock()
		m.lastErr = msg.Error()
		m.mu.Unlock()
		return msg
	}

	m.stopServer()

	tlsCfg := &tls.Config{
		MinVersion:     tls.VersionTLS12,
		GetCertificate: m.getCertificate,
	}
	srv := &http.Server{
		Addr:              addr,
		Handler:           m.handler,
		TLSConfig:         tlsCfg,
		ReadHeaderTimeout: 10 * time.Second,
	}

	m.mu.Lock()
	m.cfg = cfg
	m.bundle = b
	m.lastCheck = time.Now()
	m.srv = srv
	m.listen = addr
	m.port = port
	m.running = true
	m.lastErr = ""
	m.mu.Unlock()

	tlsLn := tls.NewListener(&proxyListener{Listener: ln}, tlsCfg)
	go func(s *http.Server, l net.Listener, a string) {
		log.Printf("TokiKey HTTPS listener started on %s (source=%s)", a, cfg.Source)
		if err := s.Serve(l); err != nil && !errors.Is(err, http.ErrServerClosed) {
			log.Printf("TokiKey HTTPS listener error on %s: %v", a, err)
			m.mu.Lock()
			if m.srv == s {
				m.running = false
				m.lastErr = err.Error()
			}
			m.mu.Unlock()
		}
	}(srv, tlsLn, addr)

	return nil
}

func (m *Manager) ReloadNow() error {
	m.mu.RLock()
	cfg := m.cfg
	running := m.running
	m.mu.RUnlock()
	if !cfg.Enabled {
		return errors.New("HTTPS 尚未启用")
	}
	if !running {
		return m.Apply(cfg)
	}
	b, err := LoadBundle(cfg)
	if err != nil {
		m.mu.Lock()
		m.lastErr = err.Error()
		m.mu.Unlock()
		return err
	}
	m.mu.Lock()
	m.bundle = b
	m.lastCheck = time.Now()
	m.lastErr = ""
	m.mu.Unlock()
	log.Printf("TokiKey HTTPS certificate reloaded manually (%s)", cfg.Source)
	return nil
}

func (m *Manager) getCertificate(_ *tls.ClientHelloInfo) (*tls.Certificate, error) {
	m.mu.RLock()
	cfg := m.cfg
	b := m.bundle
	needCheck := cfg.Source == "path" && time.Since(m.lastCheck) >= m.statInterval
	m.mu.RUnlock()

	if needCheck {
		if nb := m.maybeReloadPath(cfg, b); nb != nil {
			return nb.cert, nil
		}
	}
	if b == nil || b.cert == nil {
		return nil, errors.New("no TLS certificate loaded")
	}
	return b.cert, nil
}

func (m *Manager) maybeReloadPath(cfg store.TLSConfig, cur *loadedBundle) *loadedBundle {
	cs, err1 := os.Stat(cfg.CertPath)
	ks, err2 := os.Stat(cfg.KeyPath)
	m.mu.Lock()
	m.lastCheck = time.Now()
	m.mu.Unlock()
	if err1 != nil || err2 != nil {
		return nil
	}
	if cur != nil && cs.ModTime().Equal(cur.certModTime) && cs.Size() == cur.certSize &&
		ks.ModTime().Equal(cur.keyModTime) && ks.Size() == cur.keySize {
		return nil
	}
	nb, err := LoadBundle(cfg)
	if err != nil {
		log.Printf("TokiKey HTTPS auto-reload skipped (keeping previous cert): %v", err)
		return nil
	}
	m.mu.Lock()
	m.bundle = nb
	m.lastErr = ""
	m.mu.Unlock()
	log.Printf("TokiKey HTTPS auto-reloaded updated certificate from disk: %s", cfg.CertPath)
	return nb
}

func (m *Manager) Status() Status {
	m.mu.RLock()
	defer m.mu.RUnlock()
	st := Status{
		Enabled:   m.cfg.Enabled,
		Running:   m.running,
		Addr:      m.cfg.Addr,
		Port:      m.port,
		Source:    m.cfg.Source,
		LastError: m.lastErr,
	}
	if m.bundle != nil {
		st.LoadedAtMs = m.bundle.loadedAt.UnixMilli()
		if m.bundle.info != nil {
			cp := *m.bundle.info
			st.Cert = &cp
		}
	}
	return st
}

func (m *Manager) stopServer() {
	m.mu.Lock()
	srv := m.srv
	m.srv = nil
	m.running = false
	m.listen = ""
	m.mu.Unlock()
	if srv != nil {
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		defer cancel()
		_ = srv.Shutdown(ctx)
	}
}

func (m *Manager) Shutdown(ctx context.Context) {
	m.mu.Lock()
	srv := m.srv
	m.srv = nil
	m.running = false
	m.mu.Unlock()
	if srv != nil {
		_ = srv.Shutdown(ctx)
	}
}
