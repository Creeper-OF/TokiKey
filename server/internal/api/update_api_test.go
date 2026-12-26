package api

import (
	"bytes"
	"encoding/json"
	"net/http"
	"net/http/cookiejar"
	"net/http/httptest"
	"path/filepath"
	"strings"
	"testing"

	"tokikey-server/internal/store"
)

func TestUpdateCheckSemverMirrorsAndEndpoint(t *testing.T) {
	if !isNewerSemver("v1.6.0", "1.5.0") || !isNewerSemver("2.0.0", "1.9.9") {
		t.Fatal("expected newer semver to return true")
	}
	if isNewerSemver("1.6.0", "1.6.0") || isNewerSemver("1.4.9", "1.6.0") {
		t.Fatal("expected equal or older semver to return false")
	}

	if got := applyUpdateMirror("mirror1", "https://github.com/Creeper-OF/TokiKey/releases/download/v1.6.0/a.fpk"); !strings.HasPrefix(got, "https://gh-proxy.com/https://github.com/") {
		t.Fatalf("unexpected mirror1 url: %s", got)
	}
	if got := applyUpdateMirror("mirror2", "https://github.com/Creeper-OF/TokiKey/releases/download/v1.6.0/a.fpk"); !strings.HasPrefix(got, "https://hk.gh-proxy.com/https://github.com/") {
		t.Fatalf("unexpected mirror2 url: %s", got)
	}

	atomOut, err := parseServerReleasesAtom(`
		<feed><entry>
		  <title>TokiKey v1.7.0</title>
		  <updated>2026-12-26T00:00:00Z</updated>
		  <link href="https://github.com/Creeper-OF/TokiKey/releases/tag/v1.7.0"/>
		</entry></feed>`, "1.6.0", "mirror1")
	if err != nil || !atomOut.HasUpdate || atomOut.LatestVersion != "1.7.0" || !strings.HasPrefix(atomOut.FpkX86URL, "https://gh-proxy.com/") {
		t.Fatalf("atom fallback parse failed: %+v err=%v", atomOut, err)
	}

	fakeGH := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		_, _ = w.Write([]byte(`{
			"tag_name":"v1.7.0",
			"html_url":"https://github.com/Creeper-OF/TokiKey/releases/tag/v1.7.0",
			"body":"New release notes",
			"published_at":"2026-12-26T00:00:00Z",
			"assets":[
				{"name":"tokikey-fnos-1.7.0-x86.fpk","browser_download_url":"https://github.com/Creeper-OF/TokiKey/releases/download/v1.7.0/tokikey-fnos-1.7.0-x86.fpk"},
				{"name":"tokikey-server-linux-amd64","browser_download_url":"https://github.com/Creeper-OF/TokiKey/releases/download/v1.7.0/tokikey-server-linux-amd64"}
			]
		}`))
	}))
	defer fakeGH.Close()

	st, err := store.Open(filepath.Join(t.TempDir(), "store.json"))
	if err != nil {
		t.Fatal(err)
	}
	srv := &Server{
		Store:        st,
		Version:      "1.6.0",
		ServicePort:  18720,
		UpdateAPIURL: fakeGH.URL,
	}
	ts := httptest.NewServer(srv.Handler())
	defer ts.Close()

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
	rs, err := cli.Post(ts.URL+"/api/admin/setup", "application/json", bytes.NewReader([]byte(`{"username":"admin","password":"password123"}`)))
	if err != nil || rs.StatusCode != http.StatusOK {
		t.Fatalf("setup failed: %v %v", err, rs)
	}
	rs.Body.Close()

	ru, err := cli.Get(ts.URL + "/api/admin/update-check?channel=mirror2")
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
	if !out.HasUpdate || out.LatestVersion != "1.7.0" || out.Channel != "mirror2" || !strings.HasPrefix(out.FpkX86URL, "https://hk.gh-proxy.com/") {
		t.Fatalf("unexpected update response: %+v", out)
	}
}
