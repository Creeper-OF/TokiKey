package store

import (
	"errors"
	"regexp"
	"sort"
	"strings"
	"time"
)

var userNameRe = regexp.MustCompile(`^[a-zA-Z0-9_-]{2,32}$`)

func (s *Store) summarizeUserLocked(u *UserAccount) UserSummary {
	cnt := 0
	for _, sp := range s.state.Spaces {
		if sp.Owner == u.Username {
			cnt++
		}
	}
	return UserSummary{
		Username:    u.Username,
		Role:        u.Role,
		Disabled:    u.Disabled,
		Note:        u.Note,
		CreatedAtMs: u.CreatedAtMs,
		SpaceCount:  cnt,
	}
}

func (s *Store) VerifyUser(username, password string) (*UserSummary, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	u, ok := s.state.Users[username]
	if !ok || u.Disabled {
		return nil, false
	}
	if !VerifyPassword(password, u.PasswordHash) {
		return nil, false
	}
	sum := s.summarizeUserLocked(u)
	return &sum, true
}

func (s *Store) GetUser(username string) (*UserSummary, bool) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	u, ok := s.state.Users[username]
	if !ok {
		return nil, false
	}
	sum := s.summarizeUserLocked(u)
	return &sum, true
}

func (s *Store) ListUsers() []UserSummary {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]UserSummary, 0, len(s.state.Users))
	for _, u := range s.state.Users {
		out = append(out, s.summarizeUserLocked(u))
	}
	sort.Slice(out, func(i, j int) bool {
		if out[i].Role != out[j].Role {
			return out[i].Role == "super_admin"
		}
		if out[i].CreatedAtMs != out[j].CreatedAtMs {
			return out[i].CreatedAtMs < out[j].CreatedAtMs
		}
		return out[i].Username < out[j].Username
	})
	return out
}

func (s *Store) SetUserDisabled(username string, disabled bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	u, ok := s.state.Users[username]
	if !ok {
		return errors.New("用户不存在")
	}
	if u.Role == "super_admin" {
		return errors.New("不能禁用超级管理员账号")
	}
	u.Disabled = disabled
	return s.saveLocked()
}

func (s *Store) ResetUserPassword(username, newPassword string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	u, ok := s.state.Users[username]
	if !ok {
		return errors.New("用户不存在")
	}
	if len(newPassword) < 6 {
		return errors.New("新密码至少 6 位")
	}
	hash, err := HashPassword(newPassword)
	if err != nil {
		return err
	}
	u.PasswordHash = hash
	if u.Role == "super_admin" && s.state.Admin != nil && s.state.Admin.Username == username {
		s.state.Admin.PasswordHash = hash
	}
	return s.saveLocked()
}

func (s *Store) ChangeOwnPassword(username, oldPassword, newPassword string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	u, ok := s.state.Users[username]
	if !ok || u.Disabled {
		return errors.New("用户不存在或已禁用")
	}
	if !VerifyPassword(oldPassword, u.PasswordHash) {
		return errors.New("原密码不正确")
	}
	if len(newPassword) < 6 {
		return errors.New("新密码至少 6 位")
	}
	hash, err := HashPassword(newPassword)
	if err != nil {
		return err
	}
	u.PasswordHash = hash
	if u.Role == "super_admin" && s.state.Admin != nil && s.state.Admin.Username == username {
		s.state.Admin.PasswordHash = hash
	}
	return s.saveLocked()
}

func (s *Store) DeleteUser(username string, deleteSpaces bool) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	u, ok := s.state.Users[username]
	if !ok {
		return errors.New("用户不存在")
	}
	if u.Role == "super_admin" {
		return errors.New("不能删除超级管理员账号")
	}
	adminName := ""
	if s.state.Admin != nil {
		adminName = s.state.Admin.Username
	}
	for id, sp := range s.state.Spaces {
		if sp.Owner == username {
			if deleteSpaces {
				delete(s.state.Spaces, id)
			} else {
				sp.Owner = adminName
			}
		}
	}
	delete(s.state.Users, username)
	return s.saveLocked()
}

func (s *Store) CreateInvite(createdBy, note string, ttlHours int) (InviteRecord, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	codeHex, err := RandomHex(12)
	if err != nil {
		return InviteRecord{}, err
	}
	now := time.Now().UTC().UnixMilli()
	var exp int64
	if ttlHours > 0 {
		exp = now + int64(ttlHours)*int64(time.Hour/time.Millisecond)
	}
	rec := InviteRecord{
		Code:        "inv_" + codeHex,
		Note:        strings.TrimSpace(note),
		CreatedBy:   createdBy,
		CreatedAtMs: now,
		ExpiresAtMs: exp,
	}
	s.state.Invites[rec.Code] = &rec
	if err := s.saveLocked(); err != nil {
		return InviteRecord{}, err
	}
	return rec, nil
}

func (s *Store) ListInvites() []InviteRecord {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]InviteRecord, 0, len(s.state.Invites))
	for _, inv := range s.state.Invites {
		out = append(out, *inv)
	}
	sort.Slice(out, func(i, j int) bool { return out[i].CreatedAtMs > out[j].CreatedAtMs })
	return out
}

func (s *Store) RevokeInvite(code string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	inv, ok := s.state.Invites[code]
	if !ok {
		return errors.New("邀请码不存在")
	}
	inv.Revoked = true
	return s.saveLocked()
}

func validateInviteLocked(inv *InviteRecord, nowMs int64) error {
	if inv == nil {
		return errors.New("邀请链接无效或不存在")
	}
	if inv.Revoked {
		return errors.New("该邀请链接已被管理员撤销")
	}
	if inv.UsedBy != "" {
		return errors.New("该邀请链接已被使用")
	}
	if inv.ExpiresAtMs > 0 && nowMs > inv.ExpiresAtMs {
		return errors.New("该邀请链接已过期")
	}
	return nil
}

func (s *Store) InspectInvite(code string) (InviteRecord, error) {
	s.mu.RLock()
	defer s.mu.RUnlock()
	inv := s.state.Invites[code]
	if err := validateInviteLocked(inv, time.Now().UTC().UnixMilli()); err != nil {
		return InviteRecord{}, err
	}
	return *inv, nil
}

func (s *Store) RegisterWithInvite(code, username, password string) (UserSummary, SpaceSummary, error) {
	s.mu.Lock()
	defer s.mu.Unlock()

	now := time.Now().UTC().UnixMilli()
	inv := s.state.Invites[code]
	if err := validateInviteLocked(inv, now); err != nil {
		return UserSummary{}, SpaceSummary{}, err
	}
	username = strings.TrimSpace(username)
	if !userNameRe.MatchString(username) {
		return UserSummary{}, SpaceSummary{}, errors.New("用户名需为 2-32 位字母、数字、_ 或 -")
	}
	if len(password) < 6 {
		return UserSummary{}, SpaceSummary{}, errors.New("密码至少 6 位")
	}
	if _, exists := s.state.Users[username]; exists {
		return UserSummary{}, SpaceSummary{}, errors.New("该用户名已被占用，请更换")
	}
	hash, err := HashPassword(password)
	if err != nil {
		return UserSummary{}, SpaceSummary{}, err
	}

	u := &UserAccount{
		Username:     username,
		PasswordHash: hash,
		Role:         "user",
		Note:         inv.Note,
		CreatedAtMs:  now,
	}
	s.state.Users[username] = u
	inv.UsedBy = username
	inv.UsedAtMs = now

	// Create an isolated personal space for the new user
	spaceID := "u_" + username
	if _, taken := s.state.Spaces[spaceID]; taken {
		suf, _ := RandomHex(2)
		spaceID = spaceID + "_" + suf
	}
	tok, err := RandomSpaceToken()
	if err != nil {
		return UserSummary{}, SpaceSummary{}, err
	}
	sp := &spaceData{
		Owner: username,
		Token: tok,
		Items: make(map[string]SyncEnvelope),
	}
	s.state.Spaces[spaceID] = sp

	if err := s.saveLocked(); err != nil {
		return UserSummary{}, SpaceSummary{}, err
	}
	return s.summarizeUserLocked(u), summarizeSpace(spaceID, sp), nil
}
