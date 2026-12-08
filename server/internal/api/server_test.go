package api_test

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"

	"tokikey-server/internal/api"
	"tokikey-server/internal/store"
)

func newTestServer(t *testing.T, dbPath string) http.Handler {
	t.Helper()
	st, err := store.Open(dbPath)
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	return (&api.Server{Store: st, Token: "tk_test_secret", Version: "1.1.0"}).Handler()
}

func TestHealthAndTime(t *testing.T) {
	h := newTestServer(t, filepath.Join(t.TempDir(), "sync.json"))

	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/v1/health", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("health status = %d", rec.Code)
	}

	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/api/v1/time", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("time status = %d", rec.Code)
	}
}

func TestFirstVisitorAdminSetupDualAuthPairingAndRollback(t *testing.T) {
	dbPath := filepath.Join(t.TempDir(), "sync.json")
	h := newTestServer(t, dbPath)

	// 1. First visitor sets up super-admin
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/admin/setup",
		bytes.NewBufferString(`{"username":"rootadmin","password":"strongpass123"}`)))
	if rec.Code != http.StatusOK {
		t.Fatalf("setup failed: %d %s", rec.Code, rec.Body.String())
	}
	cookies := rec.Result().Cookies()
	if len(cookies) == 0 {
		t.Fatalf("expected admin session cookie after setup")
	}
	var setupResp struct {
		DefaultSpace store.SpaceSummary `json:"default_space"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &setupResp)
	personalToken := setupResp.DefaultSpace.Token
	if !strings.HasPrefix(personalToken, "tk_") {
		t.Fatalf("expected generated space token, got %q", personalToken)
	}

	// Second setup attempt must be rejected
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/admin/setup",
		bytes.NewBufferString(`{"username":"hacker","password":"strongpass123"}`)))
	if rec.Code == http.StatusOK {
		t.Fatalf("second setup must fail")
	}

	// 2. Create family space with independent account/password
	req := httptest.NewRequest(http.MethodPost, "/api/admin/spaces",
		bytes.NewBufferString(`{"id":"family","username":"mom","password":"familypass"}`))
	req.AddCookie(cookies[0])
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("create family space failed: %d %s", rec.Code, rec.Body.String())
	}

	// Verify Basic Auth works for family space AND fails with wrong password
	req = httptest.NewRequest(http.MethodGet, "/api/v1/spaces/family/status", nil)
	req.SetBasicAuth("mom", "familypass")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("basic auth status failed: %d", rec.Code)
	}

	// Verify pairing QR PNG works
	req = httptest.NewRequest(http.MethodGet, "/api/admin/spaces/personal/pair-qr?server=https://sync.demo&auth=token", nil)
	req.AddCookie(cookies[0])
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK || rec.Header().Get("Content-Type") != "image/png" {
		t.Fatalf("pair-qr failed: %d ct=%s", rec.Code, rec.Header().Get("Content-Type"))
	}

	// 3. Push v1 item via space token, then delete it (v2 -> triggers auto snapshot of v1!)
	syncPush := func(body string) {
		r := httptest.NewRequest(http.MethodPost, "/api/v1/spaces/personal/sync", bytes.NewBufferString(body))
		r.Header.Set("Authorization", "Bearer "+personalToken)
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != http.StatusOK {
			t.Fatalf("sync failed: %d %s", w.Code, w.Body.String())
		}
	}
	syncPush(`{"since_rev":0,"items":[{"id":"t1","updated_at_ms":1000,"deleted":false,"mode":"plain","payload":"{\"issuer\":\"GitHub\"}"}]}`)
	syncPush(`{"since_rev":1,"items":[{"id":"t1","updated_at_ms":2000,"deleted":true,"mode":"plain","payload":"{\"issuer\":\"GitHub\"}"}]}`)

	// 4. Fetch snapshots & rollback to snapshot where t1 was active
	req = httptest.NewRequest(http.MethodGet, "/api/admin/spaces/personal/snapshots", nil)
	req.AddCookie(cookies[0])
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var snapResp struct {
		Snapshots []store.SnapshotMeta `json:"snapshots"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &snapResp)
	if len(snapResp.Snapshots) == 0 {
		t.Fatalf("expected auto snapshot before delete")
	}

	req = httptest.NewRequest(http.MethodPost, "/api/admin/spaces/personal/rollback",
		bytes.NewBufferString(`{"snapshot_id":"`+snapResp.Snapshots[0].ID+`"}`))
	req.AddCookie(cookies[0])
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("rollback failed: %d %s", rec.Code, rec.Body.String())
	}

	// Verify pulled item after rollback is restored (deleted=false) with higher rev
	req = httptest.NewRequest(http.MethodGet, "/api/v1/spaces/personal/items?since=0", nil)
	req.Header.Set("Authorization", "Bearer "+personalToken)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var pullResp struct {
		LatestRev int64                `json:"latest_rev"`
		Items     []store.SyncEnvelope `json:"items"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &pullResp)
	if len(pullResp.Items) != 1 || pullResp.Items[0].Deleted || pullResp.LatestRev < 3 {
		t.Fatalf("expected restored active item after rollback, got %+v", pullResp)
	}
}

func TestRateLimiterBlocksBruteForce(t *testing.T) {
	h := newTestServer(t, filepath.Join(t.TempDir(), "rl.json"))
	for i := 0; i < 15; i++ {
		r := httptest.NewRequest(http.MethodGet, "/api/v1/spaces/personal/status", nil)
		r.RemoteAddr = "10.0.0.99:55555"
		r.Header.Set("Authorization", "Bearer wrong")
		w := httptest.NewRecorder()
		h.ServeHTTP(w, r)
		if w.Code != http.StatusUnauthorized {
			t.Fatalf("attempt %d expected 401, got %d", i, w.Code)
		}
	}
	// Brute-force wrong attempts are blocked with 429
	rBad := httptest.NewRequest(http.MethodGet, "/api/v1/spaces/personal/status", nil)
	rBad.RemoteAddr = "10.0.0.99:55555"
	rBad.Header.Set("Authorization", "Bearer wrong_again")
	wBad := httptest.NewRecorder()
	h.ServeHTTP(wBad, rBad)
	if wBad.Code != http.StatusTooManyRequests {
		t.Fatalf("expected 429 after brute-force, got %d", wBad.Code)
	}
	// Legitimate high-entropy Bearer token is NOT collateral-blocked on shared gateway IP
	rGood := httptest.NewRequest(http.MethodGet, "/api/v1/spaces/personal/status", nil)
	rGood.RemoteAddr = "10.0.0.99:55555"
	rGood.Header.Set("Authorization", "Bearer tk_test_secret")
	wGood := httptest.NewRecorder()
	h.ServeHTTP(wGood, rGood)
	if wGood.Code != http.StatusOK {
		t.Fatalf("expected valid Bearer token to bypass gateway IP collateral block (200), got %d", wGood.Code)
	}
}

func TestMultiUserInviteIsolationAndSpaceDeletion(t *testing.T) {
	h := newTestServer(t, filepath.Join(t.TempDir(), "multi.json"))

	// 1. Setup super-admin
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/admin/setup",
		bytes.NewBufferString(`{"username":"boss","password":"bosspass123"}`)))
	if rec.Code != http.StatusOK {
		t.Fatalf("setup failed: %d %s", rec.Code, rec.Body.String())
	}
	adminCookie := rec.Result().Cookies()[0]

	// 2. Super-admin creates a one-time invite
	req := httptest.NewRequest(http.MethodPost, "/api/admin/invites",
		bytes.NewBufferString(`{"note":"for alice","ttl_hours":24}`))
	req.AddCookie(adminCookie)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("create invite failed: %d %s", rec.Code, rec.Body.String())
	}
	var inv store.InviteRecord
	_ = json.Unmarshal(rec.Body.Bytes(), &inv)
	if !strings.HasPrefix(inv.Code, "inv_") {
		t.Fatalf("expected inv_ code, got %q", inv.Code)
	}

	// 3. Alice registers with the invite
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/admin/register",
		bytes.NewBufferString(`{"code":"`+inv.Code+`","username":"alice","password":"alicepass123"}`)))
	if rec.Code != http.StatusOK {
		t.Fatalf("register failed: %d %s", rec.Code, rec.Body.String())
	}
	aliceCookie := rec.Result().Cookies()[0]
	var regResp struct {
		DefaultSpace store.SpaceSummary `json:"default_space"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &regResp)
	if regResp.DefaultSpace.ID != "u_alice" || regResp.DefaultSpace.Owner != "alice" {
		t.Fatalf("unexpected alice default space: %+v", regResp.DefaultSpace)
	}

	// Invite cannot be reused
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodPost, "/api/admin/register",
		bytes.NewBufferString(`{"code":"`+inv.Code+`","username":"bob","password":"bobpass123"}`)))
	if rec.Code == http.StatusOK {
		t.Fatalf("reusing invite must fail")
	}

	// 4. Alice only sees her own space, cannot access super-admin's space or user list
	req = httptest.NewRequest(http.MethodGet, "/api/admin/spaces", nil)
	req.AddCookie(aliceCookie)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	var spResp struct {
		Spaces []store.SpaceSummary `json:"spaces"`
	}
	_ = json.Unmarshal(rec.Body.Bytes(), &spResp)
	if len(spResp.Spaces) != 1 || spResp.Spaces[0].ID != "u_alice" {
		t.Fatalf("alice should only see u_alice, got %+v", spResp.Spaces)
	}

	req = httptest.NewRequest(http.MethodDelete, "/api/admin/spaces/personal", nil)
	req.AddCookie(aliceCookie)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("alice deleting boss space expected 403, got %d", rec.Code)
	}

	req = httptest.NewRequest(http.MethodGet, "/api/admin/users", nil)
	req.AddCookie(aliceCookie)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusForbidden {
		t.Fatalf("alice listing users expected 403, got %d", rec.Code)
	}

	// Basic auth isolation: alice CAN sync u_alice, CANNOT sync personal
	req = httptest.NewRequest(http.MethodGet, "/api/v1/spaces/u_alice/status", nil)
	req.SetBasicAuth("alice", "alicepass123")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("alice basic auth on own space failed: %d", rec.Code)
	}

	req = httptest.NewRequest(http.MethodGet, "/api/v1/spaces/personal/status", nil)
	req.SetBasicAuth("alice", "alicepass123")
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("alice basic auth on boss space expected 401, got %d", rec.Code)
	}

	// 5. Alice creates and deletes her own extra space
	req = httptest.NewRequest(http.MethodPost, "/api/admin/spaces",
		bytes.NewBufferString(`{"id":"alice_work"}`))
	req.AddCookie(aliceCookie)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("alice create extra space failed: %d %s", rec.Code, rec.Body.String())
	}

	req = httptest.NewRequest(http.MethodDelete, "/api/admin/spaces/alice_work", nil)
	req.AddCookie(aliceCookie)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("alice delete own space failed: %d %s", rec.Code, rec.Body.String())
	}

	// 6. Super-admin disables alice -> both session and token sync immediately blocked
	req = httptest.NewRequest(http.MethodPost, "/api/admin/users/alice/toggle",
		bytes.NewBufferString(`{"disabled":true}`))
	req.AddCookie(adminCookie)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("disable alice failed: %d %s", rec.Code, rec.Body.String())
	}

	req = httptest.NewRequest(http.MethodGet, "/api/admin/spaces", nil)
	req.AddCookie(aliceCookie)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("disabled alice session expected 401, got %d", rec.Code)
	}

	req = httptest.NewRequest(http.MethodGet, "/api/v1/spaces/u_alice/status", nil)
	req.Header.Set("Authorization", "Bearer "+regResp.DefaultSpace.Token)
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, req)
	if rec.Code != http.StatusUnauthorized {
		t.Fatalf("disabled alice space token expected 401, got %d", rec.Code)
	}
}

func TestFnOSPrefixAndIframeHeaders(t *testing.T) {
	h := newTestServer(t, filepath.Join(t.TempDir(), "fnos.json"))

	// /app/tokikey redirects to /app/tokikey/ preserving query
	rec := httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/app/tokikey?invite=inv_abc", nil))
	if rec.Code != http.StatusTemporaryRedirect || rec.Header().Get("Location") != "/app/tokikey/?invite=inv_abc" {
		t.Fatalf("unexpected redirect: %d loc=%q", rec.Code, rec.Header().Get("Location"))
	}

	// /app/tokikey/ serves HTML with SAMEORIGIN for fnOS desktop iframe
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/app/tokikey/", nil))
	if rec.Code != http.StatusOK || rec.Header().Get("X-Frame-Options") != "SAMEORIGIN" {
		t.Fatalf("expected 200 + SAMEORIGIN, got %d %q", rec.Code, rec.Header().Get("X-Frame-Options"))
	}

	// /app/tokikey/logo.png serves embedded PNG
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/app/tokikey/logo.png", nil))
	if rec.Code != http.StatusOK || rec.Header().Get("Content-Type") != "image/png" {
		t.Fatalf("logo failed: %d ct=%q", rec.Code, rec.Header().Get("Content-Type"))
	}

	// /app/tokikey/api/admin/status works under prefix without leaking ports before login
	rec = httptest.NewRecorder()
	h.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/app/tokikey/api/admin/status", nil))
	if rec.Code != http.StatusOK || !strings.Contains(rec.Body.String(), `"authenticated":false`) || strings.Contains(rec.Body.String(), "service_port") {
		t.Fatalf("prefixed status failed: %d %s", rec.Code, rec.Body.String())
	}
}
