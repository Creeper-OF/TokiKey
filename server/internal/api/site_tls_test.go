package api_test

import (
	"bytes"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/json"
	"encoding/pem"
	"math/big"
	"net"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"tokikey-server/internal/api"
	"tokikey-server/internal/store"
	"tokikey-server/internal/tlsman"
)

func genSelfSignedPEM(t *testing.T, cn string) (certPEM, keyPEM []byte) {
	t.Helper()
	priv, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(time.Now().UnixNano()),
		Subject:      pkix.Name{CommonName: cn},
		DNSNames:     []string{cn, "localhost"},
		IPAddresses:  []net.IP{net.ParseIP("127.0.0.1")},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(48 * time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature | x509.KeyUsageKeyEncipherment,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &priv.PublicKey, priv)
	if err != nil {
		t.Fatal(err)
	}
	keyDER, err := x509.MarshalECPrivateKey(priv)
	if err != nil {
		t.Fatal(err)
	}
	certPEM = pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der})
	keyPEM = pem.EncodeToMemory(&pem.Block{Type: "EC PRIVATE KEY", Bytes: keyDER})
	return certPEM, keyPEM
}

func freeLocalAddr(t *testing.T) string {
	t.Helper()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	addr := ln.Addr().String()
	_ = ln.Close()
	return addr
}

func TestSiteSettingsTLSHotReloadAndNASBrowser(t *testing.T) {
	dir := t.TempDir()
	st, err := store.Open(filepath.Join(dir, "store.json"))
	if err != nil {
		t.Fatal(err)
	}
	srv := &api.Server{Store: st, Token: "tk_test", Version: "1.3.0", ServicePort: 18720}
	h := srv.Handler()
	mgr := tlsman.New(h)
	mgr.SetStatInterval(10 * time.Millisecond)
	srv.TLSManager = mgr
	defer mgr.Shutdown(context.Background())

	ts := httptest.NewServer(h)
	defer ts.Close()

	jar, _ := cookiejar.New(nil)
	cli := &http.Client{Jar: jar}

	// Setup super-admin
	res, err := cli.Post(ts.URL+"/api/admin/setup", "application/json", strings.NewReader(`{"username":"rootadm","password":"password123"}`))
	if err != nil || res.StatusCode != 200 {
		t.Fatalf("setup failed: %v %v", err, res)
	}
	res.Body.Close()

	// Write initial v1 cert/key to temp NAS dir
	certDir := filepath.Join(dir, "certs")
	_ = os.MkdirAll(certDir, 0o755)
	certPath := filepath.Join(certDir, "fullchain.pem")
	keyPath := filepath.Join(certDir, "privkey.pem")
	c1, k1 := genSelfSignedPEM(t, "v1.example.test")
	_ = os.WriteFile(certPath, c1, 0o600)
	_ = os.WriteFile(keyPath, k1, 0o600)

	// Browse NAS directory via /api/admin/fs
	fsRes, err := cli.Get(ts.URL + "/api/admin/fs?path=" + certDir)
	if err != nil || fsRes.StatusCode != 200 {
		t.Fatalf("fs browse failed: %v %v", err, fsRes)
	}
	var fsBody struct {
		Entries []struct {
			Name string `json:"name"`
			Kind string `json:"kind"`
		} `json:"entries"`
	}
	_ = json.NewDecoder(fsRes.Body).Decode(&fsBody)
	fsRes.Body.Close()
	if len(fsBody.Entries) != 2 {
		t.Fatalf("expected 2 cert entries, got %+v", fsBody.Entries)
	}

	// Enable HTTPS on free local port + set PublicURL
	tlsAddr := freeLocalAddr(t)
	payload, _ := json.Marshal(map[string]any{
		"public_url": "https://auth.example.com:28721/",
		"tls": map[string]any{
			"enabled":   true,
			"addr":      tlsAddr,
			"source":    "path",
			"cert_path": certPath,
			"key_path":  keyPath,
		},
	})
	upRes, err := cli.Post(ts.URL+"/api/admin/site", "application/json", bytes.NewReader(payload))
	if err != nil || upRes.StatusCode != 200 {
		t.Fatalf("update site failed: %v status=%d", err, upRes.StatusCode)
	}
	upRes.Body.Close()

	// Verify HTTPS endpoint serves v1 cert
	httpsCli := &http.Client{Transport: &http.Transport{TLSClientConfig: &tls.Config{InsecureSkipVerify: true}}}
	h1, err := httpsCli.Get("https://" + tlsAddr + "/api/v1/health")
	if err != nil || h1.StatusCode != 200 {
		t.Fatalf("https health v1 failed: %v", err)
	}
	if got := h1.TLS.PeerCertificates[0].Subject.CommonName; got != "v1.example.test" {
		t.Fatalf("expected CN v1.example.test, got %q", got)
	}
	h1.Body.Close()

	// Simulate NAS cron overwriting cert files with renewed v2 cert
	time.Sleep(30 * time.Millisecond)
	c2, k2 := genSelfSignedPEM(t, "v2.example.test")
	_ = os.WriteFile(certPath, c2, 0o600)
	_ = os.WriteFile(keyPath, k2, 0o600)
	future := time.Now().Add(2 * time.Second)
	_ = os.Chtimes(certPath, future, future)
	_ = os.Chtimes(keyPath, future, future)

	httpsCli2 := &http.Client{Transport: &http.Transport{TLSClientConfig: &tls.Config{InsecureSkipVerify: true}}}
	h2, err := httpsCli2.Get("https://" + tlsAddr + "/api/v1/health")
	if err != nil || h2.StatusCode != 200 {
		t.Fatalf("https health v2 failed: %v", err)
	}
	if got := h2.TLS.PeerCertificates[0].Subject.CommonName; got != "v2.example.test" {
		t.Fatalf("expected hot-reloaded CN v2.example.test, got %q", got)
	}
	h2.Body.Close()

	// Verify pair-qr defaults to configured PublicURL
	qrRes, err := cli.Get(ts.URL + "/api/admin/spaces/personal/pair-qr?format=uri")
	if err != nil || qrRes.StatusCode != 200 {
		t.Fatalf("pair-qr failed: %v", err)
	}
	var qrBody struct {
		URI string `json:"uri"`
	}
	_ = json.NewDecoder(qrRes.Body).Decode(&qrBody)
	qrRes.Body.Close()
	if !strings.Contains(qrBody.URI, "https%3A%2F%2Fauth.example.com%3A28721") {
		t.Fatalf("expected public_url in pair URI, got %s", qrBody.URI)
	}
}
