package mobile

import (
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"math/big"
	"net"
	"net/netip"
	"sync"
	"testing"
	"time"

	"golang.org/x/net/dns/dnsmessage"
	"tailscale.com/net/dnscache"
)

func generateTestCert(t *testing.T, dnsName string) (tls.Certificate, *x509.CertPool) {
	t.Helper()
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	tmpl := &x509.Certificate{
		SerialNumber: big.NewInt(1),
		Subject:      pkix.Name{CommonName: dnsName},
		DNSNames:     []string{dnsName},
		NotBefore:    time.Now().Add(-time.Hour),
		NotAfter:     time.Now().Add(time.Hour),
		KeyUsage:     x509.KeyUsageDigitalSignature,
		ExtKeyUsage:  []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth},
	}
	der, err := x509.CreateCertificate(rand.Reader, tmpl, tmpl, &key.PublicKey, key)
	if err != nil {
		t.Fatal(err)
	}
	cert := tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}
	parsed, err := x509.ParseCertificate(der)
	if err != nil {
		t.Fatal(err)
	}
	pool := x509.NewCertPool()
	pool.AddCert(parsed)
	return cert, pool
}

func TestFakeIPControlHostResolvesRealIPAndPreservesTLSSNI(t *testing.T) {
	const controlHost = "124-221-36-36.anyip.dev"
	const fakeIP = "198.18.0.21"
	const realIP = "124.221.36.36"

	serverCert, roots := generateTestCert(t, controlHost)
	var (
		sniMu       sync.Mutex
		observedSNI string
	)
	tlsListener, err := tls.Listen("tcp", "127.0.0.1:0", &tls.Config{
		Certificates: []tls.Certificate{serverCert},
		GetConfigForClient: func(chi *tls.ClientHelloInfo) (*tls.Config, error) {
			sniMu.Lock()
			observedSNI = chi.ServerName
			sniMu.Unlock()
			return nil, nil
		},
	})
	if err != nil {
		t.Fatal(err)
	}
	defer tlsListener.Close()

	done := make(chan struct{})
	go func() {
		defer close(done)
		conn, err := tlsListener.Accept()
		if err != nil {
			return
		}
		defer conn.Close()
		_ = conn.(*tls.Conn).Handshake()
	}()

	resolver := newFakeIPSafeResolver(fakeIPResolverConfig{
		systemLookup: func(ctx context.Context, host string) ([]netip.Addr, error) {
			if host == controlHost {
				// Simulate live macOS Shadowrocket Fake-IP response containing both
				// RFC 2544 IPv4 (198.18.0.21) and RFC 2765 SIIT IPv6 (::ffff:0:c612:15).
				return []netip.Addr{
					netip.MustParseAddr(fakeIP),
					netip.MustParseAddr("::ffff:0:c612:15"),
				}, nil
			}
			return nil, &net.DNSError{Err: "no such host", Name: host, IsNotFound: true}
		},
		// No external network calls needed for deterministic anyip.dev parsing.
		fallbackServers: []string{},
	})

	cache := &dnscache.Resolver{Forward: resolver}

	var (
		dialMu     sync.Mutex
		dialedAddr string
	)
	fwdDialer := func(ctx context.Context, network, addr string) (net.Conn, error) {
		dialMu.Lock()
		dialedAddr = addr
		dialMu.Unlock()
		if addr != realIP+":8443" {
			t.Errorf("dnscache dialed %q, want %q (must never dial Fake-IP %s)", addr, realIP+":8443", fakeIP)
			return nil, net.UnknownNetworkError("unexpected dial target: " + addr)
		}
		return (&net.Dialer{}).DialContext(ctx, "tcp", tlsListener.Addr().String())
	}

	tlsDialer := dnscache.TLSDialer(fwdDialer, cache, &tls.Config{RootCAs: roots})
	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()

	conn, err := tlsDialer(ctx, "tcp", controlHost+":8443")
	if err != nil {
		t.Fatalf("dnscache.TLSDialer failed: %v", err)
	}
	conn.Close()
	<-done

	dialMu.Lock()
	gotDial := dialedAddr
	dialMu.Unlock()
	if gotDial != realIP+":8443" {
		t.Fatalf("dialed %q, want %q", gotDial, realIP+":8443")
	}

	sniMu.Lock()
	gotSNI := observedSNI
	sniMu.Unlock()
	if gotSNI != controlHost {
		t.Fatalf("TLS SNI = %q, want %q", gotSNI, controlHost)
	}
}

func startMockUDPDNS(t *testing.T, answers map[string][]netip.Addr) string {
	t.Helper()
	pc, err := net.ListenPacket("udp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { pc.Close() })

	go func() {
		buf := make([]byte, 1500)
		for {
			n, addr, err := pc.ReadFrom(buf)
			if err != nil {
				return
			}
			var req dnsmessage.Message
			if err := req.Unpack(buf[:n]); err != nil || len(req.Questions) == 0 {
				continue
			}
			q := req.Questions[0]
			resp := dnsmessage.Message{
				Header: dnsmessage.Header{
					ID:                 req.ID,
					Response:           true,
					RecursionDesired:   req.RecursionDesired,
					RecursionAvailable: true,
					RCode:              dnsmessage.RCodeSuccess,
				},
				Questions: []dnsmessage.Question{q},
			}
			for _, ip := range answers[q.Name.String()] {
				if q.Type == dnsmessage.TypeA && ip.Is4() {
					resp.Answers = append(resp.Answers, dnsmessage.Resource{
						Header: dnsmessage.ResourceHeader{Name: q.Name, Type: dnsmessage.TypeA, Class: dnsmessage.ClassINET, TTL: 60},
						Body:   &dnsmessage.AResource{A: ip.As4()},
					})
				}
			}
			if packed, err := resp.Pack(); err == nil {
				_, _ = pc.WriteTo(packed, addr)
			}
		}
	}()
	return pc.LocalAddr().String()
}

func TestFakeIPArbitraryHostFallsBackToDirectUDPDNS(t *testing.T) {
	poisonedFallback := startMockUDPDNS(t, map[string][]netip.Addr{
		"derp.cliprelay.example.": {netip.MustParseAddr("198.19.0.5")},
	})
	cleanFallback := startMockUDPDNS(t, map[string][]netip.Addr{
		"derp.cliprelay.example.": {netip.MustParseAddr("203.0.113.42")},
	})

	resolver := newFakeIPSafeResolver(fakeIPResolverConfig{
		systemLookup: func(ctx context.Context, host string) ([]netip.Addr, error) {
			return []netip.Addr{netip.MustParseAddr("198.18.0.99")}, nil
		},
		fallbackServers: []string{poisonedFallback, cleanFallback},
		fallbackTimeout: 2 * time.Second,
	})

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()

	ips, err := resolver.LookupNetIP(ctx, "ip", "derp.cliprelay.example")
	if err != nil {
		t.Fatalf("LookupNetIP failed: %v", err)
	}
	if len(ips) != 1 || ips[0].String() != "203.0.113.42" {
		t.Fatalf("got %v, want [203.0.113.42]", ips)
	}
}

func TestNormalNonFakeIPSystemDNSPassesThroughWithoutFallback(t *testing.T) {
	fallbackCalled := false
	resolver := newFakeIPSafeResolver(fakeIPResolverConfig{
		systemLookup: func(ctx context.Context, host string) ([]netip.Addr, error) {
			return []netip.Addr{netip.MustParseAddr("93.184.216.34")}, nil
		},
		fallbackServers: []string{"127.0.0.1:1"},
		fallbackDial: func(ctx context.Context, network, address string) (net.Conn, error) {
			fallbackCalled = true
			return nil, context.DeadlineExceeded
		},
	})

	ips, err := resolver.LookupNetIP(context.Background(), "ip", "example.com")
	if err != nil {
		t.Fatalf("LookupNetIP failed: %v", err)
	}
	if fallbackCalled {
		t.Fatal("fallback DNS should not be called when system DNS returns a real IP")
	}
	if len(ips) != 1 || ips[0].String() != "93.184.216.34" {
		t.Fatalf("got %v, want [93.184.216.34]", ips)
	}
}

func TestParseEmbeddedIPv4Host(t *testing.T) {
	cases := []struct {
		host string
		want string
		ok   bool
	}{
		{"124-221-36-36.anyip.dev", "124.221.36.36", true},
		{"124-221-36-36.ANYIP.DEV.", "124.221.36.36", true},
		{"124-221-36-36.sslip.io", "124.221.36.36", true},
		{"124.221.36.36.sslip.io", "124.221.36.36", true},
		{"control-124-221-36-36.nip.io", "124.221.36.36", true},
		{"198-18-0-21.anyip.dev", "", false},
		{"198-19-255-1.sslip.io", "", false},
		{"0-0-0-0.anyip.dev", "", false},
		{"224-0-0-1.anyip.dev", "", false},
		{"01-2-3-4.anyip.dev", "", false},
		{"256-1-1-1.anyip.dev", "", false},
		{"derp.example.com", "", false},
	}
	for _, tc := range cases {
		got, ok := parseEmbeddedIPv4Host(tc.host)
		if ok != tc.ok || (ok && got.String() != tc.want) {
			t.Errorf("parseEmbeddedIPv4Host(%q) = (%v, %v), want (%s, %v)", tc.host, got, ok, tc.want, tc.ok)
		}
	}
}

func TestGlobalFakeIPSafeDNSInstalledForTsnet(t *testing.T) {
	n, err := New(t.TempDir(), "test-fakeip", "https://124-221-36-36.anyip.dev:8443", "")
	if err != nil {
		t.Fatal(err)
	}
	defer n.Close()

	if dnscache.Get().Forward == nil || !dnscache.Get().Forward.PreferGo || dnscache.Get().Forward.Dial == nil {
		t.Fatalf("dnscache.Get().Forward is not wired with Fake-IP-safe resolver: %+v", dnscache.Get().Forward)
	}
	if !net.DefaultResolver.PreferGo || net.DefaultResolver.Dial == nil {
		t.Fatalf("net.DefaultResolver is not wired with Fake-IP-safe resolver: %+v", net.DefaultResolver)
	}
}
