package tlsman

import (
	"crypto/tls"
	"crypto/x509"
	"errors"
	"fmt"
	"os"
	"strings"
	"time"

	"tokikey-server/internal/store"
)

type CertInfo struct {
	Subject     string   `json:"subject"`
	Issuer      string   `json:"issuer"`
	SANs        []string `json:"sans"`
	NotBeforeMs int64    `json:"not_before_ms"`
	NotAfterMs  int64    `json:"not_after_ms"`
	DaysLeft    int      `json:"days_left"`
	Expired     bool     `json:"expired"`
}

type loadedBundle struct {
	cert        *tls.Certificate
	info        *CertInfo
	certModTime time.Time
	certSize    int64
	keyModTime  time.Time
	keySize     int64
	loadedAt    time.Time
}

func LoadBundle(cfg store.TLSConfig) (*loadedBundle, error) {
	var (
		pair        tls.Certificate
		err         error
		certModTime time.Time
		certSize    int64
		keyModTime  time.Time
		keySize     int64
	)

	if cfg.Source == "upload" {
		if strings.TrimSpace(cfg.CertPEM) == "" || strings.TrimSpace(cfg.KeyPEM) == "" {
			return nil, errors.New("请同时提供证书 PEM 和私钥 PEM 内容")
		}
		pair, err = tls.X509KeyPair([]byte(cfg.CertPEM), []byte(cfg.KeyPEM))
		if err != nil {
			return nil, fmt.Errorf("证书或私钥 PEM 无效/不匹配: %v", err)
		}
	} else {
		if strings.TrimSpace(cfg.CertPath) == "" || strings.TrimSpace(cfg.KeyPath) == "" {
			return nil, errors.New("请填写 NAS 证书文件路径和私钥文件路径")
		}
		cs, err := os.Stat(cfg.CertPath)
		if err != nil {
			return nil, fmt.Errorf("无法读取证书文件 %s: %v", cfg.CertPath, err)
		}
		if cs.IsDir() {
			return nil, fmt.Errorf("证书路径是目录而非文件: %s", cfg.CertPath)
		}
		ks, err := os.Stat(cfg.KeyPath)
		if err != nil {
			return nil, fmt.Errorf("无法读取私钥文件 %s: %v", cfg.KeyPath, err)
		}
		if ks.IsDir() {
			return nil, fmt.Errorf("私钥路径是目录而非文件: %s", cfg.KeyPath)
		}
		certModTime, certSize = cs.ModTime(), cs.Size()
		keyModTime, keySize = ks.ModTime(), ks.Size()
		pair, err = tls.LoadX509KeyPair(cfg.CertPath, cfg.KeyPath)
		if err != nil {
			return nil, fmt.Errorf("加载证书或私钥失败（请确认配对且为 PEM 格式）: %v", err)
		}
	}

	info := parseCertInfo(&pair)
	return &loadedBundle{
		cert:        &pair,
		info:        info,
		certModTime: certModTime,
		certSize:    certSize,
		keyModTime:  keyModTime,
		keySize:     keySize,
		loadedAt:    time.Now(),
	}, nil
}

func parseCertInfo(pair *tls.Certificate) *CertInfo {
	if pair == nil || len(pair.Certificate) == 0 {
		return nil
	}
	leaf := pair.Leaf
	if leaf == nil {
		parsed, err := x509.ParseCertificate(pair.Certificate[0])
		if err != nil {
			return nil
		}
		pair.Leaf = parsed
		leaf = parsed
	}
	sans := make([]string, 0, len(leaf.DNSNames)+len(leaf.IPAddresses))
	sans = append(sans, leaf.DNSNames...)
	for _, ip := range leaf.IPAddresses {
		sans = append(sans, ip.String())
	}
	subj := leaf.Subject.CommonName
	if subj == "" && len(sans) > 0 {
		subj = sans[0]
	}
	issuer := leaf.Issuer.CommonName
	if issuer == "" && len(leaf.Issuer.Organization) > 0 {
		issuer = leaf.Issuer.Organization[0]
	}
	now := time.Now()
	days := int(time.Until(leaf.NotAfter).Hours() / 24)
	return &CertInfo{
		Subject:     subj,
		Issuer:      issuer,
		SANs:        sans,
		NotBeforeMs: leaf.NotBefore.UnixMilli(),
		NotAfterMs:  leaf.NotAfter.UnixMilli(),
		DaysLeft:    days,
		Expired:     now.After(leaf.NotAfter),
	}
}
