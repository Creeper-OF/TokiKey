package api

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"path/filepath"
	"testing"

	"tokikey-server/internal/store"
)

func TestUpdateCheckSemverAndEndpoint(t *testing.T) {
	if !isNewerSemver("v1.6.0", "1.5.0") || !isNewerSemver("2.0.0", "1.9.9") {
		t.Fatal("expected newer semver to return true")
	}
	if isNewerSemver("1.5.0", "1.5.0") || isNewerSemver("1.4.9", "1.5.0") {
		t.Fatal("expected equal or older semver to return false")
	}

	fakeGH := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{"tag_name":"v1.6.0","html_url":"https://github.com/Creeper-OF/TokiKey/releases/tag/v1.6.0","body":"New release notes","published_at":"2026-12-10T00:00:00Z"}`))
	}))
	defer fakeGH.Close()

	st, err := store.Open(filepath.Join(t.TempDir(), "store.json"))
	if err != nil {
		t.Fatal(err)
	}
	srv := &Server{
		Store:        st,
		Version:      "1.5.0",
		ServicePort:  18720,
		UpdateAPIURL: fakeGH.URL,
	}
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()

	// Unauthenticated must be blocked
	r0, err := http.Get(ts.URL + "/api/admin/update-check")
	if err != nil {
		t.Fatal(err)
	}
	r0.Body.Close()
	if r0.StatusCode != http.StatusUnauthorized {
		t.Fatalf("expected 401 for unauthenticated update-check, got %d", r0.StatusCode)
	}

	jar, _ := cookiejar.New(nil)
	cli := &http.Client{Jar: jar}
	setupBody := []byte(`{"username":"admin","password":"password123"}`)
	rs, err := cli.Post(ts.URL+"/api/admin/setup", "application/json", bytes.NewReader(setupBody))
	if err != nil || rs.StatusCode != http.StatusOK {
		t.Fatalf("setup failed: %v %v", err, rs)
	}
	rs.Body.Close()

	ru, err := cli.Get(ts.URL + "/api/admin/update-check")
	if err != nil {
		t.Fatal(err)
	}
	defer ru.Body.Close()
	if ru.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 for update-check, got %d", ru.StatusCode)
	}
	var out updateCheckResponse
	if err := json.NewDecoder(ru.Body).Decode(&out); err != nil {
		t.Fatal(err)
	}
	if !out.HasUpdate || out.LatestVersion != "1.6.0" || out.CurrentVersion != "1.5.0" {
		t.Fatalf("unexpected update response: %+v", out)
	}
}
