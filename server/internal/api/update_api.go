package api

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"strconv"
	"strings"
	"time"
)

const (
	githubRepoSlug          = "Creeper-OF/TokiKey"
	githubReleasesPageURL   = "https://github.com/Creeper-OF/TokiKey/releases"
	defaultGitHubReleaseAPI = "https://api.github.com/repos/Creeper-OF/TokiKey/releases/latest"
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
	ReleaseNotes   string `json:"release_notes"`
	PublishedAt    string `json:"published_at"`
	Repo           string `json:"repo"`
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
		n, err := strconv.Atoi(seg[:end])
		if err == nil {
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

func (s *Server) handleUpdateCheck(w http.ResponseWriter, r *http.Request) {
	apiURL := s.UpdateAPIURL
	if strings.TrimSpace(apiURL) == "" {
		apiURL = defaultGitHubReleaseAPI
	}
	ctx, cancel := context.WithTimeout(r.Context(), 8*time.Second)
	defer cancel()

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, apiURL, nil)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]any{"error": "构造更新检查请求失败"})
		return
	}
	req.Header.Set("Accept", "application/vnd.github+json")
	req.Header.Set("User-Agent", "TokiKey-Server/"+normalizeSemver(s.Version))

	cli := &http.Client{Timeout: 8 * time.Second}
	resp, err := cli.Do(req)
	if err != nil {
		writeJSON(w, http.StatusBadGateway, map[string]any{"error": fmt.Sprintf("连接 GitHub 检查更新失败: %v", err)})
		return
	}
	defer resp.Body.Close()

	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		writeJSON(w, http.StatusBadGateway, map[string]any{"error": fmt.Sprintf("GitHub 返回 HTTP %d", resp.StatusCode)})
		return
	}

	var rel ghLatestRelease
	if err := json.NewDecoder(resp.Body).Decode(&rel); err != nil {
		writeJSON(w, http.StatusBadGateway, map[string]any{"error": "解析 GitHub Release 响应失败"})
		return
	}

	cur := normalizeSemver(s.Version)
	latest := normalizeSemver(rel.TagName)
	relURL := strings.TrimSpace(rel.HTMLURL)
	if relURL == "" {
		relURL = githubReleasesPageURL
	}

	writeJSON(w, http.StatusOK, updateCheckResponse{
		CurrentVersion: cur,
		LatestVersion:  latest,
		HasUpdate:      isNewerSemver(latest, cur),
		ReleaseURL:     relURL,
		ReleaseNotes:   strings.TrimSpace(rel.Body),
		PublishedAt:    strings.TrimSpace(rel.PublishedAt),
		Repo:           githubRepoSlug,
	})
}
