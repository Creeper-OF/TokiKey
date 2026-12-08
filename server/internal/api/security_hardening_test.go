package api_test

import (
	"bytes"
	"context"
	"crypto/tls"
	"encoding/json"
	"io"
	"net"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
	"time"

	"tokikey-server/internal/api"
	"tokikey-server/internal/store"
	"tokikey-server/internal/tlsman"
)

func TestPublicHardeningRateLimitCSRFAndNoCollateralBlock(t *testing.T) {
	dir := t.TempDir()
	st, err := store.Open(filepath.Join(dir, "store.json"))
	if err != nil {
		t.Fatal(err)
	}
	srv := &api.Server{Store: st, Token: "tk_legacy_global", Version: "1.3.1", ServicePort: 18720}
	h := srv.Handler()
	mgr := tlsman.New(h)
	srv.TLSManager = mgr
	defer mgr.Shutdown(context.Background())

	ts := httptest.NewServer(h)
	defer ts.Close()

	jar, _ := cookiejar.New(nil)
	cli := &http.Client{Jar: jar}

	// 1. Setup admin and capture dedicated space token
	res, err := cli.Post(ts.URL+"/api/admin/setup", "application/json", strings.NewReader(`{"username":"secadmin","password":"StrongPass123!"}`))
	if err != nil || res.StatusCode != 200 {
		t.Fatalf("setup failed: %v", err)
	}
	var setupResp struct {
		DefaultSpace struct {
			Token string `json:"token"`
		} `json:"default_space"`
	}
	_ = json.NewDecoder(res.Body).Decode(&setupResp)
	res.Body.Close()
	spaceTok := setupResp.DefaultSpace.Token

	// 2. Unauthenticated /api/admin/status must not leak username or ports
	anon := &http.Client{}
	stRes, _ := anon.Get(ts.URL + "/api/admin/status")
	stRaw, _ := io.ReadAll(stRes.Body)
	stRes.Body.Close()
	if strings.Contains(string(stRaw), "secadmin") || strings.Contains(string(stRaw), "service_port") {
		t.Fatalf("unauthenticated status leaked sensitive fields: %s", string(stRaw))
	}

	// 3. Legacy global token is rejected after super-admin initialization
	reqLegacy, _ := http.NewRequest("GET", ts.URL+"/api/v1/spaces/personal/status", nil)
	reqLegacy.Header.Set("Authorization", "Bearer tk_legacy_global")
	rLeg, _ := anon.Do(reqLegacy)
	rLeg.Body.Close()
	if rLeg.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected legacy global token rejected (401), got %d", rLeg.StatusCode)
	}

	// 4. Cross-origin CSRF POST to /api/admin/spaces is blocked (403)
	csrfReq, _ := http.NewRequest("POST", ts.URL+"/api/admin/spaces", strings.NewReader(`{"id":"evil_space"}`))
	csrfReq.Header.Set("Content-Type", "application/json")
	csrfReq.Header.Set("Origin", "https://evil.example")
	csrfReq.Header.Set("Sec-Fetch-Site", "cross-site")
	rCsrf, _ := cli.Do(csrfReq)
	rCsrf.Body.Close()
	if rCsrf.StatusCode != http.StatusForbidden {
		t.Fatalf("expected CSRF blocked (403), got %d", rCsrf.StatusCode)
	}

	// 4b. fnOS / Nginx reverse proxy rewriting Host to localhost with browser Sec-Fetch-Site: same-origin MUST succeed
	proxyReq, _ := http.NewRequest("POST", ts.URL+"/api/admin/spaces", strings.NewReader(`{"id":"proxy_ok"}`))
	proxyReq.Header.Set("Content-Type", "application/json")
	proxyReq.Header.Set("Origin", "https://fnos.example.com:5667")
	proxyReq.Header.Set("Sec-Fetch-Site", "same-origin")
	rProxy, _ := cli.Do(proxyReq)
	rProxy.Body.Close()
	if rProxy.StatusCode != http.StatusOK {
		t.Fatalf("expected fnOS reverse-proxy same-origin POST allowed (200), got %d", rProxy.StatusCode)
	}

	// 5. Enable HTTPS + verify /api/admin/fs is blocked on public TLS (403), then test DisablePublicAdmin (404)
	certPath := filepath.Join(dir, "fullchain.pem")
	keyPath := filepath.Join(dir, "privkey.pem")
	c1, k1 := genSelfSignedPEM(t, "sec.example.test")
	_ = os.WriteFile(certPath, c1, 0o600)
	_ = os.WriteFile(keyPath, k1, 0o600)
	tlsAddr := freeLocalAddr(t)

	cfgBody, _ := json.Marshal(map[string]any{
		"public_url":           "https://auth.example.com:18721",
		"disable_public_admin": false,
		"tls": map[string]any{
			"enabled":   true,
			"addr":      tlsAddr,
			"source":    "path",
			"cert_path": certPath,
			"key_path":  keyPath,
		},
	})
	upRes, err := cli.Post(ts.URL+"/api/admin/site", "application/json", bytes.NewReader(cfgBody))
	if err != nil || upRes.StatusCode != 200 {
		t.Fatalf("enable TLS failed: %v %v", err, upRes)
	}
	upRes.Body.Close()

	httpsJar, _ := cookiejar.New(nil)
	httpsCli := &http.Client{Jar: httpsJar, Transport: &http.Transport{TLSClientConfig: &tls.Config{InsecureSkipVerify: true}}}

	// Spoofed X-Forwarded-For must NOT bypass login rate limit
	got429 := false
	for i := 0; i < 16; i++ {
		lr, _ := http.NewRequest("POST", "https://"+tlsAddr+"/api/admin/login", strings.NewReader(`{"username":"nobody`+strconv.Itoa(i)+`","password":"wrong"}`))
		lr.Header.Set("Content-Type", "application/json")
		lr.Header.Set("X-Forwarded-For", "203.0.113."+strconv.Itoa(i+1))
		resp, err := httpsCli.Do(lr)
		if err != nil {
			t.Fatal(err)
		}
		resp.Body.Close()
		if resp.StatusCode == http.StatusTooManyRequests {
			got429 = true
			break
		}
	}
	if !got429 {
		t.Fatalf("spoofed X-Forwarded-For bypassed rate limiter")
	}

	// Even while gateway IP is rate-limited on wrong sync passwords, valid 192-bit Bearer token still succeeds (no collateral DoS)
	for i := 0; i < 16; i++ {
		bad, _ := http.NewRequest("GET", "https://"+tlsAddr+"/api/v1/spaces/personal/status", nil)
		bad.SetBasicAuth("secadmin", "badpass")
		br, _ := httpsCli.Do(bad)
		br.Body.Close()
	}
	goodSync, _ := http.NewRequest("GET", "https://"+tlsAddr+"/api/v1/spaces/personal/status", nil)
	goodSync.Header.Set("Authorization", "Bearer "+spaceTok)
	gr, err := httpsCli.Do(goodSync)
	if err != nil || gr.StatusCode != 200 {
		t.Fatalf("valid Bearer token was collateral-blocked: err=%v status=%v", err, gr)
	}
	gr.Body.Close()

	// Public TLS access to /api/admin/fs must be 403 even with valid session
	fsPub, _ := httpsCli.Get("https://" + tlsAddr + "/api/admin/fs")
	fsPub.Body.Close()
	if fsPub.StatusCode != http.StatusForbidden {
		t.Fatalf("expected /api/admin/fs blocked on public TLS (403), got %d", fsPub.StatusCode)
	}

	// Turn on DisablePublicAdmin: public TLS / and /api/admin/status return 404, while /api/v1/health stays 200
	cfgBody2, _ := json.Marshal(map[string]any{
		"public_url":           "https://auth.example.com:18721",
		"disable_public_admin": true,
		"tls": map[string]any{
			"enabled":   true,
			"addr":      tlsAddr,
			"source":    "path",
			"cert_path": certPath,
			"key_path":  keyPath,
		},
	})
	up2, _ := cli.Post(ts.URL+"/api/admin/site", "application/json", bytes.NewReader(cfgBody2))
	up2.Body.Close()

	rIdx, _ := httpsCli.Get("https://" + tlsAddr + "/")
	rIdx.Body.Close()
	if rIdx.StatusCode != http.StatusNotFound {
		t.Fatalf("expected public / to return 404 when hidden, got %d", rIdx.StatusCode)
	}
	rH, _ := httpsCli.Get("https://" + tlsAddr + "/api/v1/health")
	rH.Body.Close()
	if rH.StatusCode != http.StatusOK {
		t.Fatalf("expected public /api/v1/health to remain 200, got %d", rH.StatusCode)
	}
}

func TestAuditLog7DayRetentionAndSuperAdminOnly(t *testing.T) {
	dir := t.TempDir()
	st, err := store.Open(filepath.Join(dir, "store.json"))
	if err != nil {
		t.Fatal(err)
	}
	// Inject an 8-day-old entry that must be auto-pruned
	st.RecordAudit(store.AuditEntry{
		TimeMs:  time.Now().Add(-8 * 24 * time.Hour).UnixMilli(),
		Event:   "login_ok",
		Success: true,
		IP:      "198.51.100.8",
		Channel: "public_https",
		Detail:  "expired old record",
	})

	srv := &api.Server{Store: st, Token: "tk_t", Version: "1.3.2", ServicePort: 18720}
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()

	jar, _ := cookiejar.New(nil)
	cli := &http.Client{Jar: jar}

	// Setup super-admin (records login_ok)
	r, _ := cli.Post(ts.URL+"/api/admin/setup", "application/json", strings.NewReader(`{"username":"rootadm","password":"password123"}`))
	r.Body.Close()
	// Trigger one failed login (records login_fail)
	anon := &http.Client{}
	r2, _ := anon.Post(ts.URL+"/api/admin/login", "application/json", strings.NewReader(`{"username":"rootadm","password":"wrong"}`))
	r2.Body.Close()

	// Super-admin fetches audit logs: expired 8d entry pruned, recent login_ok + login_fail present
	aRes, err := cli.Get(ts.URL + "/api/admin/audit")
	if err != nil || aRes.StatusCode != 200 {
		t.Fatalf("audit list failed: %v %v", err, aRes)
	}
	var aBody struct {
		RetentionDays int                `json:"retention_days"`
		Total         int                `json:"total"`
		FailCount     int                `json:"fail_count"`
		Logs          []store.AuditEntry `json:"logs"`
	}
	_ = json.NewDecoder(aRes.Body).Decode(&aBody)
	aRes.Body.Close()
	if aBody.RetentionDays != 7 || aBody.Total != 2 || aBody.FailCount != 1 {
		t.Fatalf("unexpected audit stats: %+v", aBody)
	}
	for _, it := range aBody.Logs {
		if it.IP == "198.51.100.8" {
			t.Fatalf("8-day-old audit record was not pruned")
		}
	}

	// Unauthenticated access to /api/admin/audit is rejected
	uRes, _ := anon.Get(ts.URL + "/api/admin/audit")
	uRes.Body.Close()
	if uRes.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 for unauthenticated audit request, got %d", uRes.StatusCode)
	}

	// Clear logs leaves single clear-audit trace
	delReq, _ := http.NewRequest(http.MethodDelete, ts.URL+"/api/admin/audit", nil)
	dRes, _ := cli.Do(delReq)
	dRes.Body.Close()
	if dRes.StatusCode != 200 {
		t.Fatalf("clear audit failed: %d", dRes.StatusCode)
	}
	aRes2, _ := cli.Get(ts.URL + "/api/admin/audit")
	var aBody2 struct {
		Total int `json:"total"`
	}
	_ = json.NewDecoder(aRes2.Body).Decode(&aBody2)
	aRes2.Body.Close()
	if aBody2.Total != 1 {
		t.Fatalf("expected 1 audit record after clear, got %d", aBody2.Total)
	}
}

func TestProxyProtocolV1AndTrustProxyRealIP(t *testing.T) {
	dir := t.TempDir()
	st, err := store.Open(filepath.Join(dir, "store.json"))
	if err != nil {
		t.Fatal(err)
	}
	srv := &api.Server{Store: st, Token: "tk_t", Version: "1.3.3", ServicePort: 18720}
	h := srv.Handler()
	mgr := tlsman.New(h)
	srv.TLSManager = mgr
	defer mgr.Shutdown(context.Background())

	ts := httptest.NewServer(h)
	defer ts.Close()
	jar, _ := cookiejar.New(nil)
	cli := &http.Client{Jar: jar}

	r, _ := cli.Post(ts.URL+"/api/admin/setup", "application/json", strings.NewReader(`{"username":"rootadm","password":"password123"}`))
	r.Body.Close()

	certPath := filepath.Join(dir, "fullchain.pem")
	keyPath := filepath.Join(dir, "privkey.pem")
	c1, k1 := genSelfSignedPEM(t, "pp.example.test")
	_ = os.WriteFile(certPath, c1, 0o600)
	_ = os.WriteFile(keyPath, k1, 0o600)
	tlsAddr := freeLocalAddr(t)

	cfgBody, _ := json.Marshal(map[string]any{
		"trust_proxy_ip": true,
		"tls": map[string]any{
			"enabled":   true,
			"addr":      tlsAddr,
			"source":    "path",
			"cert_path": certPath,
			"key_path":  keyPath,
		},
	})
	up, _ := cli.Post(ts.URL+"/api/admin/site", "application/json", bytes.NewReader(cfgBody))
	up.Body.Close()

	// 1. Send TLS request prefixed with PROXY protocol v1 header from loopback (trusted private peer)
	rawConn, err := net.Dial("tcp", tlsAddr)
	if err != nil {
		t.Fatal(err)
	}
	_, _ = rawConn.Write([]byte("PROXY TCP4 198.51.100.77 10.0.0.2 51234 18721\r\n"))
	tlsConn := tls.Client(rawConn, &tls.Config{InsecureSkipVerify: true, ServerName: "pp.example.test"})
	if err := tlsConn.Handshake(); err != nil {
		t.Fatalf("PROXY v1 + TLS handshake failed: %v", err)
	}
	_, _ = tlsConn.Write([]byte("POST /api/admin/login HTTP/1.1\r\nHost: pp.example.test\r\nContent-Type: application/json\r\nContent-Length: 39\r\nConnection: close\r\n\r\n{\"username\":\"rootadm\",\"password\":\"bad\"}"))
	_, _ = io.ReadAll(tlsConn)
	_ = tlsConn.Close()

	// 2. Send HTTP reverse-proxy request with X-Real-IP from loopback when TrustProxyIP=true
	req2, _ := http.NewRequest("POST", ts.URL+"/api/admin/login", strings.NewReader(`{"username":"rootadm","password":"bad"}`))
	req2.Header.Set("Content-Type", "application/json")
	req2.Header.Set("X-Real-IP", "203.0.113.88")
	r2, _ := (&http.Client{}).Do(req2)
	r2.Body.Close()

	aRes, _ := cli.Get(ts.URL + "/api/admin/audit")
	rawAudit, _ := io.ReadAll(aRes.Body)
	aRes.Body.Close()
	if !strings.Contains(string(rawAudit), "198.51.100.77") {
		t.Fatalf("expected PROXY v1 real IP 198.51.100.77 in audit log, got: %s", string(rawAudit))
	}
	if !strings.Contains(string(rawAudit), "203.0.113.88") {
		t.Fatalf("expected X-Real-IP 203.0.113.88 in audit log, got: %s", string(rawAudit))
	}
}

func TestSyncIdempotencyHistoryAnd30SnapshotCap(t *testing.T) {
	dir := t.TempDir()
	st, err := store.Open(filepath.Join(dir, "store.json"))
	if err != nil {
		t.Fatal(err)
	}
	srv := &api.Server{Store: st, Token: "tk_t", Version: "1.4.0", ServicePort: 18720}
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()
	jar, _ := cookiejar.New(nil)
	cli := &http.Client{Jar: jar}

	r, _ := cli.Post(ts.URL+"/api/admin/setup", "application/json", strings.NewReader(`{"username":"rootadm","password":"password123"}`))
	var setup struct {
		DefaultSpace struct {
			Token string `json:"token"`
		} `json:"default_space"`
	}
	_ = json.NewDecoder(r.Body).Decode(&setup)
	r.Body.Close()
	tok := setup.DefaultSpace.Token

	doSync := func(body string) (int, int64) {
		req, _ := http.NewRequest("POST", ts.URL+"/api/v1/spaces/personal/sync", strings.NewReader(body))
		req.Header.Set("Authorization", "Bearer "+tok)
		req.Header.Set("Content-Type", "application/json")
		resp, err := (&http.Client{}).Do(req)
		if err != nil || resp.StatusCode != 200 {
			t.Fatalf("sync failed: %v %v", err, resp)
		}
		var out struct {
			Accepted  int   `json:"accepted"`
			LatestRev int64 `json:"latest_rev"`
		}
		_ = json.NewDecoder(resp.Body).Decode(&out)
		resp.Body.Close()
		return out.Accepted, out.LatestRev
	}

	// First push accepted=1 rev=1
	acc1, rev1 := doSync(`{"since_rev":0,"device_name":"PC-Win11","change_summary":"新增 GitHub","items":[{"id":"k1","updated_at_ms":1000,"deleted":false,"mode":"plain","payload":"{\"issuer\":\"GitHub\"}"}]}`)
	if acc1 != 1 || rev1 != 1 {
		t.Fatalf("expected 1/1, got %d/%d", acc1, rev1)
	}
	// Identical re-push MUST be idempotent: accepted=0, rev unchanged
	acc2, rev2 := doSync(`{"since_rev":1,"device_name":"PC-Win11","change_summary":"重复推送","items":[{"id":"k1","updated_at_ms":1000,"deleted":false,"mode":"plain","payload":"{\"issuer\":\"GitHub\"}"}]}`)
	if acc2 != 0 || rev2 != 1 {
		t.Fatalf("expected idempotent 0/1, got %d/%d", acc2, rev2)
	}

	// Perform 34 real updates -> snapshots must be strictly capped at 30
	for i := 2; i <= 35; i++ {
		body := `{"since_rev":` + strconv.Itoa(i-1) + `,"device_name":"Android-Phone","change_summary":"更新第` + strconv.Itoa(i) + `次","items":[{"id":"k1","updated_at_ms":` + strconv.Itoa(i*1000) + `,"deleted":false,"mode":"plain","payload":"{\"issuer\":\"GitHub\",\"v\":` + strconv.Itoa(i) + `}"}]}`
		doSync(body)
	}
	snRes, _ := cli.Get(ts.URL + "/api/admin/spaces/personal/snapshots")
	var snData struct {
		MaxSnapshots int                  `json:"max_snapshots"`
		Snapshots    []store.SnapshotMeta `json:"snapshots"`
		History      []store.SyncLogEntry `json:"history"`
	}
	_ = json.NewDecoder(snRes.Body).Decode(&snData)
	snRes.Body.Close()
	if snData.MaxSnapshots != 30 || len(snData.Snapshots) != 30 {
		t.Fatalf("expected exactly 30 snapshots cap, got max=%d len=%d", snData.MaxSnapshots, len(snData.Snapshots))
	}
	if len(snData.History) != 35 || snData.History[0].DeviceName != "Android-Phone" {
		t.Fatalf("unexpected sync history: len=%d first=%+v", len(snData.History), snData.History[0])
	}
}
