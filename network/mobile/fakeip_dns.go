package mobile

import (
	"bytes"
	"context"
	"crypto/rand"
	"encoding/binary"
	"errors"
	"io"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"sync"
	"time"

	"golang.org/x/net/dns/dnsmessage"
	"tailscale.com/net/dnscache"
)

var (
	fakeIPv4Prefix           = netip.MustParsePrefix("198.18.0.0/15")
	fakeIPv4TranslatedPrefix = netip.MustParsePrefix("::ffff:0:198.18.0.0/111") // RFC 2765 SIIT (Shadowrocket macOS AAAA)
	fakeIPNAT64Prefix        = netip.MustParsePrefix("64:ff9b::198.18.0.0/111")  // RFC 6052 NAT64
	fakeIPv6PoolPrefix       = netip.MustParsePrefix("fdfe:dcba:9876::/48")      // Clash/Shadowrocket IPv6 Fake-IP pool
	defaultFallbackDNS       = []string{"223.5.5.5:53", "119.29.29.29:53", "1.1.1.1:53"}
	rawSystemResolver        = &net.Resolver{PreferGo: false}
	errFakeIPUnresolved      = errors.New("system DNS returned Fake-IP and fallback resolution failed")
	fakeIPDNSOnce            sync.Once
)

func init() {
	installFakeIPSafeDNS()
}

// installFakeIPSafeDNS wires a Fake-IP-safe resolver into both Tailscale's
// shared dnscache forwarder (used by controlclient, controlhttp, and derphttp)
// and net.DefaultResolver (used by netcheck, netns, and direct dialers).
//
// When macOS/desktop system DNS runs in Shadowrocket/Clash Fake-IP mode
// (198.18.0.0/15), tsnet binds outbound sockets to the physical interface via
// IP_BOUND_IF, so TCP SYNs to Fake-IP addresses bypass the TUN and stall
// permanently in SYN_SENT. Intercepting Fake-IP responses here resolves the
// real IP while keeping original hostnames intact for TLS SNI verification.
func installFakeIPSafeDNS() {
	fakeIPDNSOnce.Do(func() {
		r := newFakeIPSafeResolver(fakeIPResolverConfig{})
		dnscache.Get().Forward = r
		net.DefaultResolver.PreferGo = true
		net.DefaultResolver.Dial = r.Dial
	})
}

func isFakeIP(addr netip.Addr) bool {
	if !addr.IsValid() {
		return false
	}
	addr = addr.Unmap()
	if addr.Is4() {
		return fakeIPv4Prefix.Contains(addr)
	}
	return fakeIPv4TranslatedPrefix.Contains(addr) ||
		fakeIPNAT64Prefix.Contains(addr) ||
		fakeIPv6PoolPrefix.Contains(addr)
}

// parseEmbeddedIPv4Host deterministically extracts an embedded IPv4 address
// from <a-b-c-d>.anyip.dev, sslip.io, or nip.io hostnames when system DNS
// returns a Fake-IP.
func parseEmbeddedIPv4Host(host string) (netip.Addr, bool) {
	h := strings.ToLower(strings.TrimSuffix(strings.TrimSpace(host), "."))
	if h == "" {
		return netip.Addr{}, false
	}
	var prefix string
	var allowLabelPrefix bool
	switch {
	case strings.HasSuffix(h, ".anyip.dev"):
		prefix = strings.TrimSuffix(h, ".anyip.dev")
	case strings.HasSuffix(h, ".sslip.io"):
		prefix = strings.TrimSuffix(h, ".sslip.io")
		allowLabelPrefix = true
	case strings.HasSuffix(h, ".nip.io"):
		prefix = strings.TrimSuffix(h, ".nip.io")
		allowLabelPrefix = true
	default:
		return netip.Addr{}, false
	}
	if prefix == "" {
		return netip.Addr{}, false
	}
	labels := strings.Split(prefix, ".")
	if len(labels) >= 4 {
		if ip, ok := parseStrictIPv4Octets(labels[len(labels)-4:]); ok {
			return ip, true
		}
	}
	lastLabel := labels[len(labels)-1]
	dashParts := strings.Split(lastLabel, "-")
	if len(dashParts) == 4 {
		if ip, ok := parseStrictIPv4Octets(dashParts); ok {
			return ip, true
		}
	} else if allowLabelPrefix && len(dashParts) > 4 {
		if ip, ok := parseStrictIPv4Octets(dashParts[len(dashParts)-4:]); ok {
			return ip, true
		}
	}
	return netip.Addr{}, false
}

func parseStrictIPv4Octets(parts []string) (netip.Addr, bool) {
	if len(parts) != 4 {
		return netip.Addr{}, false
	}
	var octets [4]byte
	for i, part := range parts {
		if len(part) == 0 || len(part) > 3 {
			return netip.Addr{}, false
		}
		if len(part) > 1 && part[0] == '0' {
			return netip.Addr{}, false
		}
		v, err := strconv.Atoi(part)
		if err != nil || v < 0 || v > 255 {
			return netip.Addr{}, false
		}
		octets[i] = byte(v)
	}
	ip := netip.AddrFrom4(octets)
	if isFakeIP(ip) || ip.IsUnspecified() || ip.IsMulticast() {
		return netip.Addr{}, false
	}
	return ip, true
}

type fakeIPResolverConfig struct {
	systemLookup    func(ctx context.Context, host string) ([]netip.Addr, error)
	fallbackServers []string
	fallbackDial    func(ctx context.Context, network, address string) (net.Conn, error)
	fallbackTimeout time.Duration
}

type fakeIPResolverEngine struct {
	systemLookup    func(ctx context.Context, host string) ([]netip.Addr, error)
	fallbackServers []string
	fallbackDial    func(ctx context.Context, network, address string) (net.Conn, error)
	fallbackTimeout time.Duration
}

func newFakeIPSafeResolver(cfg fakeIPResolverConfig) *net.Resolver {
	eng := &fakeIPResolverEngine{
		systemLookup:    cfg.systemLookup,
		fallbackServers: cfg.fallbackServers,
		fallbackDial:    cfg.fallbackDial,
		fallbackTimeout: cfg.fallbackTimeout,
	}
	if eng.systemLookup == nil {
		eng.systemLookup = func(ctx context.Context, host string) ([]netip.Addr, error) {
			return rawSystemResolver.LookupNetIP(ctx, "ip", host)
		}
	}
	if len(eng.fallbackServers) == 0 {
		eng.fallbackServers = defaultFallbackDNS
	}
	if eng.fallbackDial == nil {
		eng.fallbackDial = (&net.Dialer{Timeout: 2 * time.Second}).DialContext
	}
	if eng.fallbackTimeout <= 0 {
		eng.fallbackTimeout = 2500 * time.Millisecond
	}
	return &net.Resolver{
		PreferGo: true,
		Dial:     eng.dial,
	}
}

func (e *fakeIPResolverEngine) dial(ctx context.Context, network, server string) (net.Conn, error) {
	return &fakeIPDNSConn{
		ctx:     ctx,
		engine:  e,
		network: network,
		server:  server,
	}, nil
}

func (e *fakeIPResolverEngine) resolve(ctx context.Context, host string, qtype dnsmessage.Type) ([]netip.Addr, dnsmessage.RCode) {
	sysIPs, sysErr := e.systemLookup(ctx, host)
	var realIPs []netip.Addr
	sawFakeIP := false
	for _, raw := range sysIPs {
		ip := raw.Unmap()
		if !ip.IsValid() {
			continue
		}
		if isFakeIP(ip) {
			sawFakeIP = true
			continue
		}
		realIPs = append(realIPs, ip)
	}

	if !sawFakeIP {
		if sysErr != nil && len(realIPs) == 0 {
			var dnsErr *net.DNSError
			if errors.As(sysErr, &dnsErr) && dnsErr.IsNotFound {
				return nil, dnsmessage.RCodeNameError
			}
			return nil, dnsmessage.RCodeServerFailure
		}
		return filterIPsForQType(realIPs, qtype), dnsmessage.RCodeSuccess
	}

	// System DNS returned a Fake-IP (198.18.0.0/15 or its synthetic IPv6 form).
	// Discard the entire poisoned system response and resolve the real IP.
	if embedded, ok := parseEmbeddedIPv4Host(host); ok {
		if qtype == dnsmessage.TypeA {
			return []netip.Addr{embedded}, dnsmessage.RCodeSuccess
		}
		return nil, dnsmessage.RCodeSuccess
	}

	fallbackIPs, err := e.directUDPDNSLookup(ctx, host, qtype)
	if err == nil {
		if len(fallbackIPs) > 0 {
			return fallbackIPs, dnsmessage.RCodeSuccess
		}
		if qtype == dnsmessage.TypeAAAA {
			return nil, dnsmessage.RCodeSuccess
		}
	}
	return nil, dnsmessage.RCodeServerFailure
}

func filterIPsForQType(ips []netip.Addr, qtype dnsmessage.Type) []netip.Addr {
	var out []netip.Addr
	for _, ip := range ips {
		switch qtype {
		case dnsmessage.TypeA:
			if ip.Is4() {
				out = append(out, ip)
			}
		case dnsmessage.TypeAAAA:
			if ip.Is6() {
				out = append(out, ip)
			}
		}
	}
	return out
}

func (e *fakeIPResolverEngine) directUDPDNSLookup(ctx context.Context, host string, qtype dnsmessage.Type) ([]netip.Addr, error) {
	if len(e.fallbackServers) == 0 {
		return nil, errFakeIPUnresolved
	}
	lookupCtx, cancel := context.WithTimeout(ctx, e.fallbackTimeout)
	defer cancel()

	type lookupResult struct {
		ips      []netip.Addr
		noError  bool
		err      error
	}
	results := make(chan lookupResult, len(e.fallbackServers))
	for _, server := range e.fallbackServers {
		srv := server
		go func() {
			ips, noErr, err := querySingleUDPDNS(lookupCtx, e.fallbackDial, srv, host, qtype)
			results <- lookupResult{ips: ips, noError: noErr, err: err}
		}()
	}

	sawEmptySuccess := false
	var lastErr error
	for range e.fallbackServers {
		select {
		case res := <-results:
			if res.err == nil && len(res.ips) > 0 {
				cancel()
				return res.ips, nil
			}
			if res.err == nil && res.noError {
				sawEmptySuccess = true
			} else if res.err != nil {
				lastErr = res.err
			}
		case <-lookupCtx.Done():
			return nil, lookupCtx.Err()
		}
	}
	if sawEmptySuccess {
		return nil, nil
	}
	if lastErr != nil {
		return nil, lastErr
	}
	return nil, errFakeIPUnresolved
}

func querySingleUDPDNS(ctx context.Context, dialFn func(context.Context, string, string) (net.Conn, error), server, host string, qtype dnsmessage.Type) ([]netip.Addr, bool, error) {
	fqdn := host
	if !strings.HasSuffix(fqdn, ".") {
		fqdn += "."
	}
	qname, err := dnsmessage.NewName(fqdn)
	if err != nil {
		return nil, false, err
	}
	var idBytes [2]byte
	if _, err := rand.Read(idBytes[:]); err != nil {
		return nil, false, err
	}
	txID := binary.BigEndian.Uint16(idBytes[:])
	msg := dnsmessage.Message{
		Header: dnsmessage.Header{
			ID:               txID,
			RecursionDesired: true,
		},
		Questions: []dnsmessage.Question{
			{
				Name:  qname,
				Type:  qtype,
				Class: dnsmessage.ClassINET,
			},
		},
	}
	reqBytes, err := msg.Pack()
	if err != nil {
		return nil, false, err
	}

	conn, err := dialFn(ctx, "udp", server)
	if err != nil {
		return nil, false, err
	}
	defer conn.Close()

	if deadline, ok := ctx.Deadline(); ok {
		_ = conn.SetDeadline(deadline)
	}
	if _, err := conn.Write(reqBytes); err != nil {
		return nil, false, err
	}
	buf := make([]byte, 1500)
	n, err := conn.Read(buf)
	if err != nil {
		return nil, false, err
	}
	var resp dnsmessage.Message
	if err := resp.Unpack(buf[:n]); err != nil {
		return nil, false, err
	}
	if resp.ID != txID || !resp.Response {
		return nil, false, errors.New("mismatched DNS response")
	}
	if resp.RCode != dnsmessage.RCodeSuccess {
		return nil, false, errors.New("non-success DNS rcode")
	}
	var ips []netip.Addr
	sawFake := false
	for _, ans := range resp.Answers {
		switch body := ans.Body.(type) {
		case *dnsmessage.AResource:
			if qtype == dnsmessage.TypeA {
				ip := netip.AddrFrom4(body.A)
				if isFakeIP(ip) {
					sawFake = true
					continue
				}
				ips = append(ips, ip)
			}
		case *dnsmessage.AAAAResource:
			if qtype == dnsmessage.TypeAAAA {
				ip := netip.AddrFrom16(body.AAAA).Unmap()
				if isFakeIP(ip) {
					sawFake = true
					continue
				}
				ips = append(ips, ip)
			}
		}
	}
	if sawFake && len(ips) == 0 {
		return nil, false, errFakeIPUnresolved
	}
	return ips, true, nil
}

// fakeIPDNSConn is an in-process stream net.Conn (intentionally NOT
// implementing net.PacketConn so net.Resolver.exchange uses clean 2-byte
// length-prefixed DNS stream framing).
type fakeIPDNSConn struct {
	ctx      context.Context
	engine   *fakeIPResolverEngine
	network  string
	server   string
	mu       sync.Mutex
	reqBuf   bytes.Buffer
	respBuf  bytes.Buffer
	deadline time.Time
	closed   bool
}

func (c *fakeIPDNSConn) Write(p []byte) (int, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.closed {
		return 0, net.ErrClosed
	}
	c.reqBuf.Write(p)
	data := c.reqBuf.Bytes()
	if len(data) < 2 {
		return len(p), nil
	}
	msgLen := int(binary.BigEndian.Uint16(data[:2]))
	if len(data) < 2+msgLen {
		return len(p), nil
	}
	rawQuery := append([]byte(nil), data[2:2+msgLen]...)
	c.reqBuf.Next(2 + msgLen)

	respPacket, err := c.handleQuery(rawQuery)
	if err != nil {
		return 0, err
	}
	var lenPrefix [2]byte
	binary.BigEndian.PutUint16(lenPrefix[:], uint16(len(respPacket)))
	c.respBuf.Write(lenPrefix[:])
	c.respBuf.Write(respPacket)
	return len(p), nil
}

func (c *fakeIPDNSConn) handleQuery(rawQuery []byte) ([]byte, error) {
	var req dnsmessage.Message
	if err := req.Unpack(rawQuery); err != nil {
		return nil, err
	}
	if len(req.Questions) == 0 {
		return nil, errors.New("empty DNS query")
	}
	q := req.Questions[0]
	if q.Type != dnsmessage.TypeA && q.Type != dnsmessage.TypeAAAA {
		return c.forwardRawDNS(rawQuery)
	}
	host := strings.TrimSuffix(q.Name.String(), ".")
	ctx := c.ctx
	if ctx == nil {
		ctx = context.Background()
	}
	var cancel context.CancelFunc
	if !c.deadline.IsZero() {
		ctx, cancel = context.WithDeadline(ctx, c.deadline)
		defer cancel()
	}
	ips, rcode := c.engine.resolve(ctx, host, q.Type)
	resp := dnsmessage.Message{
		Header: dnsmessage.Header{
			ID:                 req.ID,
			Response:           true,
			RecursionDesired:   req.RecursionDesired,
			RecursionAvailable: true,
			RCode:              rcode,
		},
		Questions: []dnsmessage.Question{q},
	}
	for _, ip := range ips {
		switch q.Type {
		case dnsmessage.TypeA:
			if ip.Is4() {
				resp.Answers = append(resp.Answers, dnsmessage.Resource{
					Header: dnsmessage.ResourceHeader{
						Name:  q.Name,
						Type:  dnsmessage.TypeA,
						Class: dnsmessage.ClassINET,
						TTL:   60,
					},
					Body: &dnsmessage.AResource{A: ip.As4()},
				})
			}
		case dnsmessage.TypeAAAA:
			if ip.Is6() {
				resp.Answers = append(resp.Answers, dnsmessage.Resource{
					Header: dnsmessage.ResourceHeader{
						Name:  q.Name,
						Type:  dnsmessage.TypeAAAA,
						Class: dnsmessage.ClassINET,
						TTL:   60,
					},
					Body: &dnsmessage.AAAAResource{AAAA: ip.As16()},
				})
			}
		}
	}
	return resp.Pack()
}

func (c *fakeIPDNSConn) forwardRawDNS(rawQuery []byte) ([]byte, error) {
	ctx := c.ctx
	if ctx == nil {
		ctx = context.Background()
	}
	var cancel context.CancelFunc
	if !c.deadline.IsZero() {
		ctx, cancel = context.WithDeadline(ctx, c.deadline)
		defer cancel()
	}
	netw := c.network
	if netw == "" {
		netw = "udp"
	}
	var d net.Dialer
	upstream, err := d.DialContext(ctx, netw, c.server)
	if err != nil {
		return nil, err
	}
	defer upstream.Close()
	if !c.deadline.IsZero() {
		_ = upstream.SetDeadline(c.deadline)
	}
	if strings.HasPrefix(netw, "tcp") {
		var lp [2]byte
		binary.BigEndian.PutUint16(lp[:], uint16(len(rawQuery)))
		if _, err := upstream.Write(append(lp[:], rawQuery...)); err != nil {
			return nil, err
		}
		if _, err := io.ReadFull(upstream, lp[:]); err != nil {
			return nil, err
		}
		resp := make([]byte, binary.BigEndian.Uint16(lp[:]))
		if _, err := io.ReadFull(upstream, resp); err != nil {
			return nil, err
		}
		return resp, nil
	}
	if _, err := upstream.Write(rawQuery); err != nil {
		return nil, err
	}
	buf := make([]byte, 4096)
	n, err := upstream.Read(buf)
	if err != nil {
		return nil, err
	}
	return buf[:n], nil
}

func (c *fakeIPDNSConn) Read(p []byte) (int, error) {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.closed {
		return 0, net.ErrClosed
	}
	if c.respBuf.Len() == 0 {
		return 0, io.EOF
	}
	return c.respBuf.Read(p)
}

func (c *fakeIPDNSConn) Close() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.closed = true
	return nil
}

func (c *fakeIPDNSConn) LocalAddr() net.Addr  { return dummyDNSAddr("local") }
func (c *fakeIPDNSConn) RemoteAddr() net.Addr { return dummyDNSAddr(c.server) }
func (c *fakeIPDNSConn) SetDeadline(t time.Time) error {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.deadline = t
	return nil
}
func (c *fakeIPDNSConn) SetReadDeadline(t time.Time) error  { return c.SetDeadline(t) }
func (c *fakeIPDNSConn) SetWriteDeadline(t time.Time) error { return c.SetDeadline(t) }

type dummyDNSAddr string

func (a dummyDNSAddr) Network() string { return "tcp" }
func (a dummyDNSAddr) String() string  { return string(a) }
