package store

import (
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"sort"
	"sync"
	"time"
)

const (
	maxSnapshotsPerSpace = 30
	maxSyncHistoryItems  = 100
)

type SyncLogEntry struct {
	ID         string `json:"id"`
	TimeMs     int64  `json:"time_ms"`
	DeviceName string `json:"device_name"`
	Summary    string `json:"summary"`
	Accepted   int    `json:"accepted"`
	Rev        int64  `json:"rev"`
}

// SyncEnvelope matches spec/vault-sync-spec-v1.md section 4.3.
type SyncEnvelope struct {
	ID          string `json:"id"`
	UpdatedAtMs int64  `json:"updated_at_ms"`
	Deleted     bool   `json:"deleted"`
	Mode        string `json:"mode"` // "e2ee" | "plain"
	Payload     string `json:"payload"`
	ServerRev   int64  `json:"server_rev"`
}

type SpaceSnapshot struct {
	ID          string                  `json:"id"`
	CreatedAtMs int64                   `json:"created_at_ms"`
	Rev         int64                   `json:"rev"`
	ActiveCount int                     `json:"active_count"`
	TotalCount  int                     `json:"total_count"`
	Note        string                  `json:"note"`
	Items       map[string]SyncEnvelope `json:"items"`
}

type SpaceSummary struct {
	ID            string `json:"id"`
	Owner         string `json:"owner"`
	Token         string `json:"token"`
	HasAccount    bool   `json:"has_account"`
	Username      string `json:"username,omitempty"`
	LatestRev     int64  `json:"latest_rev"`
	LastSyncMs    int64  `json:"last_sync_ms"`
	ActiveCount   int    `json:"active_count"`
	DeletedCount  int    `json:"deleted_count"`
	SnapshotCount int    `json:"snapshot_count"`
}

type UserAccount struct {
	Username     string `json:"username"`
	PasswordHash string `json:"password_hash"`
	Role         string `json:"role"` // "super_admin" | "user"
	Disabled     bool   `json:"disabled"`
	Note         string `json:"note,omitempty"`
	CreatedAtMs  int64  `json:"created_at_ms"`
}

type UserSummary struct {
	Username    string `json:"username"`
	Role        string `json:"role"`
	Disabled    bool   `json:"disabled"`
	Note        string `json:"note,omitempty"`
	CreatedAtMs int64  `json:"created_at_ms"`
	SpaceCount  int    `json:"space_count"`
}

type InviteRecord struct {
	Code        string `json:"code"`
	Note        string `json:"note,omitempty"`
	CreatedBy   string `json:"created_by"`
	CreatedAtMs int64  `json:"created_at_ms"`
	ExpiresAtMs int64  `json:"expires_at_ms"` // 0 = never expires
	UsedBy      string `json:"used_by,omitempty"`
	UsedAtMs    int64  `json:"used_at_ms,omitempty"`
	Revoked     bool   `json:"revoked,omitempty"`
}

type SnapshotMeta struct {
	ID          string `json:"id"`
	CreatedAtMs int64  `json:"created_at_ms"`
	Rev         int64  `json:"rev"`
	ActiveCount int    `json:"active_count"`
	TotalCount  int    `json:"total_count"`
	Note        string `json:"note"`
}

type AdminAccount struct {
	Username     string `json:"username"`
	PasswordHash string `json:"password_hash"`
	CreatedAtMs  int64  `json:"created_at_ms"`
}

type spaceData struct {
	Owner        string                  `json:"owner,omitempty"`
	Token        string                  `json:"token,omitempty"`
	Username     string                  `json:"username,omitempty"`
	PasswordHash string                  `json:"password_hash,omitempty"`
	LatestRev    int64                   `json:"latest_rev"`
	LastSyncMs   int64                   `json:"last_sync_ms"`
	Items        map[string]SyncEnvelope `json:"items"`
	Snapshots    []SpaceSnapshot         `json:"snapshots,omitempty"`
	History      []SyncLogEntry          `json:"history,omitempty"`
}

type persistedState struct {
	Version  int                      `json:"version"`
	Token    string                   `json:"token,omitempty"` // legacy / global fallback token
	Admin    *AdminAccount            `json:"admin,omitempty"`
	Users    map[string]*UserAccount  `json:"users,omitempty"`
	Invites  map[string]*InviteRecord `json:"invites,omitempty"`
	Spaces   map[string]*spaceData    `json:"spaces"`
	Settings SiteSettings             `json:"settings,omitempty"`
}

type Store struct {
	mu      sync.RWMutex
	path    string
	state   persistedState
	auditMu sync.Mutex
	audits  []AuditEntry
}

func Open(path string) (*Store, error) {
	s := &Store{
		path: path,
		state: persistedState{
			Version: 3,
			Users:   make(map[string]*UserAccount),
			Invites: make(map[string]*InviteRecord),
			Spaces:  make(map[string]*spaceData),
		},
	}
	s.loadAuditsLocked()
	raw, err := os.ReadFile(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return s, nil
		}
		return nil, err
	}
	if len(raw) == 0 {
		return s, nil
	}
	if err := json.Unmarshal(raw, &s.state); err != nil {
		return nil, err
	}
	if s.state.Spaces == nil {
		s.state.Spaces = make(map[string]*spaceData)
	}
	if s.state.Users == nil {
		s.state.Users = make(map[string]*UserAccount)
	}
	if s.state.Invites == nil {
		s.state.Invites = make(map[string]*InviteRecord)
	}
	// Auto-migrate legacy single Admin into Users map
	if s.state.Admin != nil && s.state.Admin.Username != "" {
		if _, ok := s.state.Users[s.state.Admin.Username]; !ok {
			s.state.Users[s.state.Admin.Username] = &UserAccount{
				Username:     s.state.Admin.Username,
				PasswordHash: s.state.Admin.PasswordHash,
				Role:         "super_admin",
				CreatedAtMs:  s.state.Admin.CreatedAtMs,
			}
		}
	}
	adminName := ""
	if s.state.Admin != nil {
		adminName = s.state.Admin.Username
	}
	for _, sp := range s.state.Spaces {
		if sp.Items == nil {
			sp.Items = make(map[string]SyncEnvelope)
		}
		if sp.Owner == "" && adminName != "" {
			sp.Owner = adminName
		}
	}
	return s, nil
}

func (s *Store) IsInitialized() bool {
	s.mu.RLock()
	defer s.mu.RUnlock()
	return s.state.Admin != nil && s.state.Admin.Username != ""
}

func (s *Store) AdminUsername() string {
	s.mu.RLock()
	defer s.mu.RUnlock()
	if s.state.Admin == nil {
		return ""
	}
	return s.state.Admin.Username
}

func (s *Store) SetupAdmin(username, password string) (SpaceSummary, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.state.Admin != nil && s.state.Admin.Username != "" {
		return SpaceSummary{}, errors.New("超级管理员已初始化，不能重复设置")
	}
	if len(username) < 2 || len(password) < 6 {
		return SpaceSummary{}, errors.New("管理员用户名至少 2 位，密码至少 6 位")
	}
	hash, err := HashPassword(password)
	if err != nil {
		return SpaceSummary{}, err
	}
	now := time.Now().UTC().UnixMilli()
	s.state.Admin = &AdminAccount{
		Username:     username,
		PasswordHash: hash,
		CreatedAtMs:  now,
	}
	s.state.Users[username] = &UserAccount{
		Username:     username,
		PasswordHash: hash,
		Role:         "super_admin",
		CreatedAtMs:  now,
	}
	// Ensure default "personal" space exists with its own dedicated token owned by super-admin
	sp, ok := s.state.Spaces["personal"]
	if !ok {
		tok, err := RandomSpaceToken()
		if err != nil {
			return SpaceSummary{}, err
		}
		sp = &spaceData{
			Owner: username,
			Token: tok,
			Items: make(map[string]SyncEnvelope),
		}
		s.state.Spaces["personal"] = sp
	} else {
		if sp.Owner == "" {
			sp.Owner = username
		}
		if sp.Token == "" {
			tok, err := RandomSpaceToken()
			if err != nil {
				return SpaceSummary{}, err
			}
			sp.Token = tok
		}
	}
	if err := s.saveLocked(); err != nil {
		return SpaceSummary{}, err
	}
	return summarizeSpace("personal", sp), nil
}

func (s *Store) VerifyAdmin(username, password string) bool {
	s.mu.RLock()
	defer s.mu.RUnlock()
	if s.state.Admin == nil {
		return false
	}
	return s.state.Admin.Username == username && VerifyPassword(password, s.state.Admin.PasswordHash)
}

func (s *Store) EnsureToken(provided string) (string, bool, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if provided != "" {
		if s.state.Token != provided {
			s.state.Token = provided
			if err := s.saveLocked(); err != nil {
				return "", false, err
			}
		}
		return provided, false, nil
	}
	if s.state.Token != "" {
		return s.state.Token, false, nil
	}
	return "", true, nil
}

func (s *Store) SaveGeneratedToken(token string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	s.state.Token = token
	return s.saveLocked()
}

func summarizeSpace(id string, sp *spaceData) SpaceSummary {
	active, deleted := 0, 0
	for _, it := range sp.Items {
		if it.Deleted {
			deleted++
		} else {
			active++
		}
	}
	return SpaceSummary{
		ID:            id,
		Owner:         sp.Owner,
		Token:         sp.Token,
		HasAccount:    sp.Username != "" && sp.PasswordHash != "",
		Username:      sp.Username,
		LatestRev:     sp.LatestRev,
		LastSyncMs:    sp.LastSyncMs,
		ActiveCount:   active,
		DeletedCount:  deleted,
		SnapshotCount: len(sp.Snapshots),
	}
}

func (s *Store) ListSpaces() []SpaceSummary {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]SpaceSummary, 0, len(s.state.Spaces))
	for id, sp := range s.state.Spaces {
		out = append(out, summarizeSpace(id, sp))
	}
	sort.Slice(out, func(i, j int) bool { return out[i].ID < out[j].ID })
	return out
}

func (s *Store) ListSpacesForUser(username, role string) []SpaceSummary {
	if role == "super_admin" {
		return s.ListSpaces()
	}
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]SpaceSummary, 0)
	for id, sp := range s.state.Spaces {
		if sp.Owner == username {
			out = append(out, summarizeSpace(id, sp))
		}
	}
	sort.Slice(out, func(i, j int) bool { return out[i].ID < out[j].ID })
	return out
}

func (s *Store) CanAccessSpace(spaceID, username, role string) bool {
	if role == "super_admin" {
		return true
	}
	s.mu.RLock()
	defer s.mu.RUnlock()
	sp, ok := s.state.Spaces[spaceID]
	if !ok {
		return false
	}
	return sp.Owner == username
}

func (s *Store) CreateOrUpdateSpaceForUser(owner, role, id, username, password string, clearAccount bool) (SpaceSummary, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	sp, ok := s.state.Spaces[id]
	if !ok {
		tok, err := RandomSpaceToken()
		if err != nil {
			return SpaceSummary{}, err
		}
		sp = &spaceData{Owner: owner, Token: tok, Items: make(map[string]SyncEnvelope)}
		s.state.Spaces[id] = sp
	} else {
		if role != "super_admin" && sp.Owner != owner {
			return SpaceSummary{}, errors.New("该空间 ID 已被其他用户占用，请换一个名称")
		}
		if sp.Owner == "" {
			sp.Owner = owner
		}
	}
	if sp.Token == "" {
		tok, err := RandomSpaceToken()
		if err != nil {
			return SpaceSummary{}, err
		}
		sp.Token = tok
	}
	if clearAccount {
		sp.Username = ""
		sp.PasswordHash = ""
	} else if username != "" || password != "" {
		if len(username) < 2 || len(password) < 4 {
			return SpaceSummary{}, errors.New("空间账号至少 2 位，密码至少 4 位")
		}
		h, err := HashPassword(password)
		if err != nil {
			return SpaceSummary{}, err
		}
		sp.Username = username
		sp.PasswordHash = h
	}
	if err := s.saveLocked(); err != nil {
		return SpaceSummary{}, err
	}
	return summarizeSpace(id, sp), nil
}

func (s *Store) RotateSpaceToken(id string) (SpaceSummary, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	sp, ok := s.state.Spaces[id]
	if !ok {
		return SpaceSummary{}, errors.New("空间不存在")
	}
	tok, err := RandomSpaceToken()
	if err != nil {
		return SpaceSummary{}, err
	}
	sp.Token = tok
	if err := s.saveLocked(); err != nil {
		return SpaceSummary{}, err
	}
	return summarizeSpace(id, sp), nil
}

func (s *Store) DeleteSpace(id string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if _, ok := s.state.Spaces[id]; !ok {
		return errors.New("空间不存在")
	}
	delete(s.state.Spaces, id)
	return s.saveLocked()
}

// AuthorizeSpace checks Bearer token (space-specific or legacy global) OR Basic auth (space account, owner user account, or super-admin).
func (s *Store) AuthorizeSpace(spaceID, bearerToken, basicUser, basicPass, globalFallbackToken string) bool {
	s.mu.RLock()
	defer s.mu.RUnlock()

	sp := s.state.Spaces[spaceID]
	ownerDisabled := false
	if sp != nil && sp.Owner != "" {
		if ownerAcc, ok := s.state.Users[sp.Owner]; ok && ownerAcc.Disabled {
			ownerDisabled = true
		}
	}

	if bearerToken != "" {
		if sp != nil && !ownerDisabled && sp.Token != "" && SecureEqual(bearerToken, sp.Token) {
			return true
		}
		// Legacy global fallback token is only accepted before first-boot super-admin initialization.
		if s.state.Admin == nil || s.state.Admin.Username == "" {
			if s.state.Token != "" && SecureEqual(bearerToken, s.state.Token) {
				return true
			}
			if globalFallbackToken != "" && SecureEqual(bearerToken, globalFallbackToken) {
				return true
			}
		}
	}
	if basicUser != "" && basicPass != "" {
		if sp != nil && !ownerDisabled && sp.Username != "" && sp.Username == basicUser && VerifyPassword(basicPass, sp.PasswordHash) {
			return true
		}
		if u, ok := s.state.Users[basicUser]; ok && !u.Disabled && VerifyPassword(basicPass, u.PasswordHash) {
			if u.Role == "super_admin" || (sp != nil && sp.Owner == basicUser) {
				return true
			}
		}
	}
	return false
}

func (s *Store) ListSnapshots(spaceID string) ([]SnapshotMeta, error) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	sp, ok := s.state.Spaces[spaceID]
	if !ok {
		return nil, errors.New("空间不存在")
	}
	out := make([]SnapshotMeta, 0, len(sp.Snapshots))
	for i := len(sp.Snapshots) - 1; i >= 0; i-- {
		sn := sp.Snapshots[i]
		out = append(out, SnapshotMeta{
			ID:          sn.ID,
			CreatedAtMs: sn.CreatedAtMs,
			Rev:         sn.Rev,
			ActiveCount: sn.ActiveCount,
			TotalCount:  sn.TotalCount,
			Note:        sn.Note,
		})
	}
	return out, nil
}

func cloneItems(src map[string]SyncEnvelope) map[string]SyncEnvelope {
	cp := make(map[string]SyncEnvelope, len(src))
	for k, v := range src {
		cp[k] = v
	}
	return cp
}

func appendSnapshotLocked(sp *spaceData, note string) {
	if len(sp.Items) == 0 {
		return
	}
	active := 0
	for _, it := range sp.Items {
		if !it.Deleted {
			active++
		}
	}
	id, _ := RandomHex(6)
	sp.Snapshots = append(sp.Snapshots, SpaceSnapshot{
		ID:          "snap_" + id,
		CreatedAtMs: time.Now().UTC().UnixMilli(),
		Rev:         sp.LatestRev,
		ActiveCount: active,
		TotalCount:  len(sp.Items),
		Note:        note,
		Items:       cloneItems(sp.Items),
	})
	if len(sp.Snapshots) > maxSnapshotsPerSpace {
		sp.Snapshots = sp.Snapshots[len(sp.Snapshots)-maxSnapshotsPerSpace:]
	}
}

// Rollback restores a space to a historical snapshot with fresh timestamps & higher server_rev
// so every connected client automatically recognizes and pulls the restored state.
func (s *Store) Rollback(spaceID, snapshotID string) (SpaceSummary, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	sp, ok := s.state.Spaces[spaceID]
	if !ok {
		return SpaceSummary{}, errors.New("空间不存在")
	}
	var target *SpaceSnapshot
	for i := range sp.Snapshots {
		if sp.Snapshots[i].ID == snapshotID {
			target = &sp.Snapshots[i]
			break
		}
	}
	if target == nil {
		return SpaceSummary{}, errors.New("快照不存在")
	}
	appendSnapshotLocked(sp, "回滚前自动备份")

	now := time.Now().UTC().UnixMilli()
	restored := make(map[string]SyncEnvelope, len(target.Items)+len(sp.Items))
	// Mark items that did not exist in the snapshot as soft-deleted tombstones so clients remove them cleanly
	for id, cur := range sp.Items {
		if _, inSnap := target.Items[id]; !inSnap {
			sp.LatestRev++
			cur.Deleted = true
			cur.UpdatedAtMs = now
			cur.ServerRev = sp.LatestRev
			restored[id] = cur
		}
	}
	for id, env := range target.Items {
		sp.LatestRev++
		env.UpdatedAtMs = now
		env.ServerRev = sp.LatestRev
		restored[id] = env
	}
	sp.Items = restored
	sp.LastSyncMs = now
	if err := s.saveLocked(); err != nil {
		return SpaceSummary{}, err
	}
	return summarizeSpace(spaceID, sp), nil
}

func (s *Store) SpaceLatestRev(space string) int64 {
	s.mu.RLock()
	defer s.mu.RUnlock()
	sp, ok := s.state.Spaces[space]
	if !ok {
		return 0
	}
	return sp.LatestRev
}

func (s *Store) ListSince(space string, sinceRev int64) ([]SyncEnvelope, int64) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	sp, ok := s.state.Spaces[space]
	if !ok {
		return []SyncEnvelope{}, 0
	}
	out := make([]SyncEnvelope, 0)
	for _, item := range sp.Items {
		if item.ServerRev > sinceRev {
			out = append(out, item)
		}
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].ServerRev != out[j].ServerRev {
			return out[i].ServerRev < out[j].ServerRev
		}
		return out[i].ID < out[j].ID
	})
	return out, sp.LatestRev
}

func (s *Store) ListSyncHistory(spaceID string) ([]SyncLogEntry, error) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	sp, ok := s.state.Spaces[spaceID]
	if !ok {
		return nil, errors.New("空间不存在")
	}
	out := make([]SyncLogEntry, 0, len(sp.History))
	for i := len(sp.History) - 1; i >= 0; i-- {
		out = append(out, sp.History[i])
	}
	return out, nil
}

func appendSyncHistoryLocked(sp *spaceData, deviceName, summary string, accepted int) {
	dev := truncateStr(deviceName, 48)
	if dev == "" {
		dev = "未知设备"
	}
	sum := truncateStr(summary, 200)
	if sum == "" {
		sum = "同步更新"
	}
	id, _ := RandomHex(6)
	sp.History = append(sp.History, SyncLogEntry{
		ID:         "syn_" + id,
		TimeMs:     time.Now().UTC().UnixMilli(),
		DeviceName: dev,
		Summary:    sum,
		Accepted:   accepted,
		Rev:        sp.LatestRev,
	})
	if len(sp.History) > maxSyncHistoryItems {
		sp.History = sp.History[len(sp.History)-maxSyncHistoryItems:]
	}
}

func sameEnvelopeContent(a, b SyncEnvelope) bool {
	return a.UpdatedAtMs == b.UpdatedAtMs &&
		a.Deleted == b.Deleted &&
		a.Mode == b.Mode &&
		a.Payload == b.Payload
}

func shouldReplace(existing, incoming SyncEnvelope) bool {
	if sameEnvelopeContent(existing, incoming) {
		return false
	}
	if incoming.UpdatedAtMs != existing.UpdatedAtMs {
		return incoming.UpdatedAtMs > existing.UpdatedAtMs
	}
	if incoming.Deleted != existing.Deleted {
		return incoming.Deleted && !existing.Deleted
	}
	return incoming.Payload > existing.Payload
}

func (s *Store) Sync(space string, sinceRev int64, incoming []SyncEnvelope) (accepted int, changes []SyncEnvelope, latestRev int64, err error) {
	return s.SyncWithMeta(space, sinceRev, incoming, "", "")
}

func (s *Store) SyncWithMeta(space string, sinceRev int64, incoming []SyncEnvelope, deviceName, changeSummary string) (accepted int, changes []SyncEnvelope, latestRev int64, err error) {
	s.mu.Lock()
	defer s.mu.Unlock()

	sp, ok := s.state.Spaces[space]
	if !ok {
		tok, _ := RandomSpaceToken()
		sp = &spaceData{Token: tok, Items: make(map[string]SyncEnvelope)}
		s.state.Spaces[space] = sp
	}

	// Pre-check if any incoming item will genuinely mutate state (content-idempotent: identical envelopes are no-ops)
	willMutate := false
	for _, item := range incoming {
		if item.ID == "" {
			continue
		}
		if item.Mode != "e2ee" && item.Mode != "plain" {
			return 0, nil, sp.LatestRev, errors.New("invalid sync item mode: must be e2ee or plain")
		}
		cur, exists := sp.Items[item.ID]
		if !exists || shouldReplace(cur, item) {
			willMutate = true
			break
		}
	}
	if willMutate && len(sp.Items) > 0 {
		note := "同步变更前自动快照"
		dev := truncateStr(deviceName, 40)
		sum := truncateStr(changeSummary, 120)
		if dev != "" && sum != "" {
			note = "[" + dev + "] " + sum + "（变更前备份）"
		} else if dev != "" {
			note = "[" + dev + "] 同步变更前自动快照"
		} else if sum != "" {
			note = sum + "（变更前备份）"
		}
		appendSnapshotLocked(sp, note)
	}

	for _, item := range incoming {
		if item.ID == "" {
			continue
		}
		cur, exists := sp.Items[item.ID]
		if !exists || shouldReplace(cur, item) {
			sp.LatestRev++
			item.ServerRev = sp.LatestRev
			sp.Items[item.ID] = item
			accepted++
		}
	}

	if accepted > 0 {
		sp.LastSyncMs = time.Now().UTC().UnixMilli()
		appendSyncHistoryLocked(sp, deviceName, changeSummary, accepted)
		if err := s.saveLocked(); err != nil {
			return 0, nil, sp.LatestRev, err
		}
	}

	out := make([]SyncEnvelope, 0)
	for _, item := range sp.Items {
		if item.ServerRev > sinceRev {
			out = append(out, item)
		}
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].ServerRev != out[j].ServerRev {
			return out[i].ServerRev < out[j].ServerRev
		}
		return out[i].ID < out[j].ID
	})
	return accepted, out, sp.LatestRev, nil
}

func (s *Store) saveLocked() error {
	if s.path == "" {
		return nil
	}
	if err := os.MkdirAll(filepath.Dir(s.path), 0o755); err != nil {
		return err
	}
	raw, err := json.MarshalIndent(&s.state, "", "  ")
	if err != nil {
		return err
	}
	// Rolling backup of previous good file before atomic rename
	if old, err := os.ReadFile(s.path); err == nil && len(old) > 0 {
		_ = os.WriteFile(s.path+".bak", old, 0o600)
	}
	tmp := s.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, s.path)
}
