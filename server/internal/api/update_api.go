package api

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"regexp"
	"strconv"
	"strings"
	"time"
)

const (
	githubRepoSlug          = "Creeper-OF/TokiKey"
	githubReleasesPageURL   = "https://github.com/Creeper-OF/TokiKey/releases"
	defaultGitHubReleaseAPI = "https://api.github.com/repos/Creeper-OF/TokiKey/releases/latest"
	defaultGitHubAtomURL    = "https://github.com/Creeper-OF/TokiKey/releases.atom"
	mirror1Prefix           = "https://gh-proxy.com/"
	mirror2Prefix           = "https://hk.gh-proxy.com/"
)

var (
	atomEntryRe   = regexp.MustCompile(`(?s)<entry>(.*?)</entry>`)
	atomTagHrefRe = regexp.MustCompile(`href="([^"]+/releases/tag/([^"?#]+))"`)
	atomTitleRe   = regexp.MustCompile(`<title>([^<]+)</title>`)
	atomUpdatedRe = regexp.MustCompile(`<updated>([^<]+)</updated>`)
)

type ghReleaseAsset struct {
	Name               string `json:"name"`
	BrowserDownloadURL string `json:"browser_download_url"`
}

type ghLatestRelease struct {
	TagName     string           `json:"tag_name"`
	HTMLURL     string           `json:"html_url"`
	Body        string           `json:"body"`
	PublishedAt string           `json:"published_at"`
	Assets      []ghReleaseAsset `json:"assets"`
}

type updateCheckResponse struct {
	CurrentVersion string `json:"current_version"`
	LatestVersion  string `json:"latest_version"`
	HasUpdate      bool   `json:"has_update"`
	ReleaseURL     string `json:"release_url"`
	DownloadURL    string `json:"download_url"`
	FpkX86URL      string `json:"fpk_x86_url,omitempty"`
	FpkArmURL      string `json:"fpk_arm_url,omitempty"`
	ReleaseNotes   string `json:"release_notes"`
	PublishedAt    string `json:"published_at"`
	Channel        string `json:"channel"`
	Repo           string `json:"repo"`
}

func normalizeUpdateChannel(ch string) string {
	switch strings.ToLower(strings.TrimSpace(ch)) {
	case "mirror1":
		return "mirror1"
	case "mirror2":
		return "mirror2"
	default:
		return "direct"
	}
}

func applyUpdateMirror(ch, rawURL string) string {
	clean := strings.TrimSpace(rawURL)
	if clean == "" {
		return ""
	}
	var prefix string
	switch normalizeUpdateChannel(ch) {
	case "mirror1":
		prefix = mirror1Prefix
	case "mirror2":
		prefix = mirror2Prefix
	default:
		return clean
	}
	if strings.HasPrefix(strings.ToLower(clean), strings.ToLower(prefix)) {
		return clean
	}
	return prefix + clean
}

func normalizeSemver(v string) string {
	v = strings.TrimSpace(v)
	v = strings.TrimPrefix(strings.TrimPrefix(v, "v"), "V")
	if i := strings.IndexByte(v, '-'); i >= 0 {
		v = v[:i]
	}
	return v
}

func parseSemverParts(v string) []int {
	norm := normalizeSemver(v)
	if norm == "" {
		return nil
	}
	raw := strings.Split(norm, ".")
	parts := make([]int, 0, len(raw))
	for _, seg := range raw {
		end := 0
		for end < len(seg) && seg[end] >= '0' && seg[end] <= '9' {
			end++
		}
		if end == 0 {
			continue
		}
		if n, err := strconv.Atoi(seg[:end]); err == nil {
			parts = append(parts, n)
		}
	}
	return parts
}

func isNewerSemver(candidate, current string) bool {
	a := parseSemverParts(candidate)
	b := parseSemverParts(current)
	if len(a) == 0 || len(b) == 0 {
		return false
	}
	n := len(a)
	if len(b) > n {
		n = len(b)
	}
	for i := 0; i < n; i++ {
		av, bv := 0, 0
		if i < len(a) {
			av = a[i]
		}
		if i < len(b) {
			bv = b[i]
		}
		if av != bv {
			return av > bv
		}
	}
	return false
}

func parseServerReleasesAtom(rawXML, curVer, ch string) (updateCheckResponse, error) {
	em := atomEntryRe.FindStringSubmatch(rawXML)
	if len(em) < 2 {
		return updateCheckResponse{}, fmt.Errorf("镜像站未返回有效 Release 列表")
	}
	entry := em[1]
	tm := atomTagHrefRe.FindStringSubmatch(entry)
	if len(tm) < 3 {
		return updateCheckResponse{}, fmt.Errorf("镜像站响应中未找到版本标签")
	}
	relURL := strings.TrimSpace(tm[1])
	tag := strings.TrimSpace(tm[2])
	latest := normalizeSemver(tag)

	var title, updated string
	if m := atomTitleRe.FindStringSubmatch(entry); len(m) >= 2 {
		title = strings.TrimSpace(m[1])
	}
	if m := atomUpdatedRe.FindStringSubmatch(entry); len(m) >= 2 {
		updated = strings.TrimSpace(m[1])
	}
	baseDL := fmt.Sprintf("https://github.com/%s/releases/download/%s", githubRepoSlug, tag)
	fpkX86 := applyUpdateMirror(ch, fmt.Sprintf("%s/tokikey-fnos-%s-x86.fpk", baseDL, latest))
	fpkArm := applyUpdateMirror(ch, fmt.Sprintf("%s/tokikey-fnos-%s-arm.fpk", baseDL, latest))
	linuxBin := applyUpdateMirror(ch, fmt.Sprintf("%s/tokikey-server-linux-amd64", baseDL))

	return updateCheckResponse{
		CurrentVersion: curVer,
		LatestVersion:  latest,
		HasUpdate:      isNewerSemver(latest, curVer),
		ReleaseURL:     relURL,
		DownloadURL:    linuxBin,
		FpkX86URL:      fpkX86,
		FpkArmURL:      fpkArm,
		ReleaseNotes:   title,
		PublishedAt:    updated,
		Channel:        ch,
		Repo:           githubRepoSlug,
	}, nil
}

func (s *Server) fetchTextWithTimeout(parent context.Context, urlStr, accept, curVer string) (string, int, error) {
	ctx, cancel := context.WithTimeout(parent, 8*time.Second)
	defer cancel()
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, urlStr, nil)
	if err != nil {
		return "", 0, err
	}
	req.Header.Set("Accept", accept)
	req.Header.Set("User-Agent", "TokiKey-Server/"+curVer)
	cli := &http.Client{Timeout: 8 * time.Second}
	resp, err := cli.Do(req)
	if err != nil {
		return "", 0, err
	}
	defer resp.Body.Close()
	raw, err := io.ReadAll(io.LimitReader(resp.Body, 2<<20))
	if err != nil {
		return "", resp.StatusCode, err
	}
	return string(raw), resp.StatusCode, nil
}

func (s *Server) handleUpdateCheck(w http.ResponseWriter, r *http.Request) {
	ch := normalizeUpdateChannel(r.URL.Query().Get("channel"))
	cur := normalizeSemver(s.Version)

	apiURL := s.UpdateAPIURL
	if strings.TrimSpace(apiURL) == "" {
		apiURL = applyUpdateMirror(ch, defaultGitHubReleaseAPI)
	}

	body, code, err := s.fetchTextWithTimeout(r.Context(), apiURL, "application/vnd.github+json", cur)
	if err == nil && code >= 200 && code < 300 {
		var rel ghLatestRelease
		if jerr := json.Unmarshal([]byte(body), &rel); jerr == nil && strings.TrimSpace(rel.TagName) != "" {
			latest := normalizeSemver(rel.TagName)
			relURL := strings.TrimSpace(rel.HTMLURL)
			if relURL == "" {
				relURL = githubReleasesPageURL
			}
			var dlLinux, fpkX86, fpkArm string
			for _, a := range rel.Assets {
				nl := strings.ToLower(a.Name)
				u := strings.TrimSpace(a.BrowserDownloadURL)
				if u == "" {
					continue
				}
				switch {
				case strings.Contains(nl, "tokikey-fnos-") && strings.HasSuffix(nl, "-x86.fpk"):
					fpkX86 = applyUpdateMirror(ch, u)
				case strings.Contains(nl, "tokikey-fnos-") && strings.HasSuffix(nl, "-arm.fpk"):
					fpkArm = applyUpdateMirror(ch, u)
				case nl == "tokikey-server-linux-amd64":
					dlLinux = applyUpdateMirror(ch, u)
				}
			}
			if dlLinux == "" {
				dlLinux = applyUpdateMirror(ch, relURL)
			}
			writeJSON(w, http.StatusOK, updateCheckResponse{
				CurrentVersion: cur,
				LatestVersion:  latest,
				HasUpdate:      isNewerSemver(latest, cur),
				ReleaseURL:     relURL,
				DownloadURL:    dlLinux,
				FpkX86URL:      fpkX86,
				FpkArmURL:      fpkArm,
				ReleaseNotes:   strings.TrimSpace(rel.Body),
				PublishedAt:    strings.TrimSpace(rel.PublishedAt),
				Channel:        ch,
				Repo:           githubRepoSlug,
			})
			return
		}
	}

	// Mirror fallback via github.com/releases.atom
	if ch != "direct" && strings.TrimSpace(s.UpdateAPIURL) == "" {
		atomURL := applyUpdateMirror(ch, defaultGitHubAtomURL)
		if xmlText, acode, aerr := s.fetchTextWithTimeout(r.Context(), atomURL, "application/atom+xml, application/xml, */*", cur); aerr == nil && acode >= 200 && acode < 300 {
			if out, perr := parseServerReleasesAtom(xmlText, cur, ch); perr == nil {
				writeJSON(w, http.StatusOK, out)
				return
			}
		}
	}

	if err != nil {
		writeJSON(w, http.StatusBadGateway, map[string]any{"error": fmt.Sprintf("连接更新源失败: %v", err)})
		return
	}
	writeJSON(w, http.StatusBadGateway, map[string]any{"error": fmt.Sprintf("更新源返回异常 (HTTP %d)", code)})
}
