package api

import (
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
)

type fsEntry struct {
	Name   string `json:"name"`
	Path   string `json:"path"`
	IsDir  bool   `json:"is_dir"`
	Size   int64  `json:"size,omitempty"`
	ModMs  int64  `json:"mod_ms,omitempty"`
	Kind   string `json:"kind,omitempty"` // "cert" | "key" | ""
}

func classifyCertFile(name string) string {
	low := strings.ToLower(name)
	ext := filepath.Ext(low)
	if strings.Contains(low, "privkey") || strings.Contains(low, "private") || ext == ".key" {
		return "key"
	}
	if ext == ".crt" || ext == ".cer" || ext == ".pem" || strings.Contains(low, "fullchain") || strings.Contains(low, "cert") {
		return "cert"
	}
	return ""
}

func discoverShortcutDirs() []string {
	candidates := []string{
		"/usr/trim/var/trim_connect/ssls",
		"/etc/letsencrypt/live",
		"/etc/ssl",
		"/vol1",
		"/vol2",
		"/vol1/1000",
		"/root",
		"/home",
	}
	if v := os.Getenv("TRIM_PKGVAR"); v != "" {
		candidates = append(candidates, v)
	}
	out := make([]string, 0, len(candidates))
	seen := make(map[string]bool)
	for _, p := range candidates {
		c := filepath.Clean(p)
		if seen[c] {
			continue
		}
		if st, err := os.Stat(c); err == nil && st.IsDir() {
			seen[c] = true
			out = append(out, c)
		}
	}
	if len(out) == 0 {
		out = append(out, "/")
	}
	return out
}

func (s *Server) handleBrowseFS(w http.ResponseWriter, r *http.Request) {
	shortcuts := discoverShortcutDirs()
	reqPath := strings.TrimSpace(r.URL.Query().Get("path"))
	showAll := r.URL.Query().Get("all") == "1"
	if reqPath == "" {
		reqPath = shortcuts[0]
	}
	clean := filepath.Clean(reqPath)
	st, err := os.Stat(clean)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "目录不存在或无权访问: " + err.Error()})
		return
	}
	if !st.IsDir() {
		clean = filepath.Dir(clean)
	}

	dirEntries, err := os.ReadDir(clean)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]any{"error": "无法读取目录: " + err.Error()})
		return
	}

	items := make([]fsEntry, 0, len(dirEntries))
	for _, de := range dirEntries {
		name := de.Name()
		isDir := de.IsDir()
		kind := ""
		if !isDir {
			kind = classifyCertFile(name)
			if !showAll && kind == "" {
				continue
			}
		}
		full := filepath.Join(clean, name)
		var size, modMs int64
		if info, err := de.Info(); err == nil {
			size = info.Size()
			modMs = info.ModTime().UnixMilli()
		}
		items = append(items, fsEntry{
			Name:  name,
			Path:  full,
			IsDir: isDir,
			Size:  size,
			ModMs: modMs,
			Kind:  kind,
		})
	}
	sort.Slice(items, func(i, j int) bool {
		if items[i].IsDir != items[j].IsDir {
			return items[i].IsDir
		}
		return strings.ToLower(items[i].Name) < strings.ToLower(items[j].Name)
	})

	parent := filepath.Dir(clean)
	if parent == clean {
		parent = ""
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"path":      clean,
		"parent":    parent,
		"shortcuts": shortcuts,
		"entries":   items,
	})
}
