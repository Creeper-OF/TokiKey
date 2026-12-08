package tlsman

import (
	"bufio"
	"bytes"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"strconv"
	"strings"
	"sync"
	"time"
)

var proxyV2Sig = []byte{0x0d, 0x0a, 0x0d, 0x0a, 0x00, 0x0d, 0x0a, 0x51, 0x55, 0x49, 0x54, 0x0a}

// isPrivateOrLoopbackPeer ensures only trusted local/WireGuard/LAN forwarders
// (e.g. 10.0.0.1, 127.0.0.1, 192.168.x.x) may supply a PROXY protocol header.
func isPrivateOrLoopbackPeer(addr net.Addr) bool {
	if addr == nil {
		return false
	}
	host, _, err := net.SplitHostPort(addr.String())
	if err != nil {
		host = addr.String()
	}
	ip := net.ParseIP(host)
	if ip == nil {
		return false
	}
	return ip.IsLoopback() || ip.IsPrivate() || ip.IsLinkLocalUnicast()
}

type proxyConn struct {
	net.Conn
	br        *bufio.Reader
	once      sync.Once
	remote    net.Addr
	sniffable bool
}

func (c *proxyConn) ensureSniffed() {
	c.once.Do(func() {
		if !c.sniffable {
			return
		}
		c.remote = sniffProxyHeader(c.Conn, c.br)
	})
}

func (c *proxyConn) Read(p []byte) (int, error) {
	c.ensureSniffed()
	return c.br.Read(p)
}

func (c *proxyConn) RemoteAddr() net.Addr {
	c.ensureSniffed()
	if c.remote != nil {
		return c.remote
	}
	return c.Conn.RemoteAddr()
}

// proxyListener wraps a TCP listener and transparently extracts the real client IP
// when a trusted private/WireGuard forwarder prepends a PROXY protocol v1 or v2 header.
// Direct TLS connections without a PROXY header pass through untouched.
type proxyListener struct {
	net.Listener
}

func (l *proxyListener) Accept() (net.Conn, error) {
	raw, err := l.Listener.Accept()
	if err != nil {
		return nil, err
	}
	if !isPrivateOrLoopbackPeer(raw.RemoteAddr()) {
		return raw, nil
	}
	return &proxyConn{
		Conn:      raw,
		br:        bufio.NewReaderSize(raw, 512),
		sniffable: true,
	}, nil
}

func sniffProxyHeader(raw net.Conn, br *bufio.Reader) net.Addr {
	_ = raw.SetReadDeadline(time.Now().Add(3 * time.Second))
	defer func() { _ = raw.SetReadDeadline(time.Time{}) }()

	head, err := br.Peek(6)
	if err != nil {
		return nil
	}

	// PROXY protocol v1: "PROXY TCP4 <src> <dst> <sport> <dport>\r\n"
	if bytes.Equal(head, []byte("PROXY ")) {
		line, err := br.ReadString('\n')
		if err != nil {
			return nil
		}
		return parseProxyV1(line)
	}

	// PROXY protocol v2: 12-byte binary signature
	if bytes.Equal(head, proxyV2Sig[:6]) {
		sig, err := br.Peek(16)
		if err == nil && bytes.Equal(sig[:12], proxyV2Sig) {
			if addr, err := readProxyV2(br); err == nil {
				return addr
			}
		}
	}

	return nil
}

func parseProxyV1(line string) net.Addr {
	fields := strings.Fields(strings.TrimSpace(line))
	if len(fields) < 6 || fields[0] != "PROXY" {
		return nil
	}
	if fields[1] != "TCP4" && fields[1] != "TCP6" {
		return nil
	}
	ip := net.ParseIP(fields[2])
	port, err := strconv.Atoi(fields[4])
	if ip == nil || err != nil || port < 0 || port > 65535 {
		return nil
	}
	return &net.TCPAddr{IP: ip, Port: port}
}

func readProxyV2(br *bufio.Reader) (net.Addr, error) {
	var hdr [16]byte
	if _, err := io.ReadFull(br, hdr[:]); err != nil {
		return nil, err
	}
	verCmd := hdr[12]
	if verCmd>>4 != 2 {
		return nil, errors.New("bad proxy v2 version")
	}
	famProto := hdr[13]
	addrLen := int(binary.BigEndian.Uint16(hdr[14:16]))
	if addrLen < 0 || addrLen > 4096 {
		return nil, errors.New("bad proxy v2 length")
	}
	payload := make([]byte, addrLen)
	if _, err := io.ReadFull(br, payload); err != nil {
		return nil, err
	}
	if verCmd&0x0f != 1 { // 0 = LOCAL healthcheck, 1 = PROXY
		return nil, nil
	}
	switch famProto >> 4 {
	case 1: // AF_INET
		if len(payload) < 12 {
			return nil, nil
		}
		ip := net.IP(append([]byte(nil), payload[0:4]...))
		port := int(binary.BigEndian.Uint16(payload[8:10]))
		return &net.TCPAddr{IP: ip, Port: port}, nil
	case 2: // AF_INET6
		if len(payload) < 36 {
			return nil, nil
		}
		ip := net.IP(append([]byte(nil), payload[0:16]...))
		port := int(binary.BigEndian.Uint16(payload[32:34]))
		return &net.TCPAddr{IP: ip, Port: port}, nil
	}
	return nil, nil
}
