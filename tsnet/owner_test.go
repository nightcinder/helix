package helixtsnet

import (
	"bytes"
	"context"
	"errors"
	"io"
	"log"
	"net"
	"net/netip"
	"os"
	"os/exec"
	"runtime"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"syscall"
	"testing"
	"time"
)

const otherProcessEnv = "HELIX_RELAY_TEST_PEER"

// TestMain lets the test binary run as a second process that stands in for another app.
func TestMain(m *testing.M) {
	if target := os.Getenv(otherProcessEnv); target != "" {
		os.Exit(otherProcess(os.Args[len(os.Args)-1], target))
	}
	os.Exit(m.Run())
}

// otherProcess exits 0 when the relay answers it and 3 when it gets nothing.
func otherProcess(proto, target string) int {
	conn, err := net.DialTimeout(proto, target, time.Second)
	if err != nil {
		return 2
	}
	defer conn.Close()
	conn.SetDeadline(time.Now().Add(time.Second))
	if _, err := conn.Write([]byte("let me in")); err != nil {
		return 3
	}
	if tcp, ok := conn.(*net.TCPConn); ok {
		tcp.CloseWrite()
	}
	if n, _ := conn.Read(make([]byte, 64)); n > 0 {
		return 0
	}
	return 3
}

type countingDialer struct {
	loopbackDialer
	dials *atomic.Int32
}

func (d countingDialer) dial(ctx context.Context, addr string) (net.Conn, error) {
	d.dials.Add(1)
	return d.loopbackDialer.dial(ctx, addr)
}

func (d countingDialer) openPacket(ctx context.Context, addr string) (net.PacketConn, net.Addr, error) {
	d.dials.Add(1)
	return d.loopbackDialer.openPacket(ctx, addr)
}

func TestRelayRefusesAnotherProcess(t *testing.T) {
	for proto, echo := range map[string]func() string{
		"tcp": func() string { return tcpEcho(t) },
		"udp": func() string { return udpEcho(t) },
	} {
		t.Run(proto, func(t *testing.T) {
			dialer := countingDialer{dials: new(atomic.Int32)}
			addr := relayAddress(t, dialer, proto, echo(), time.Second)
			cmd := exec.Command(os.Args[0], proto+"4")
			cmd.Env = append(os.Environ(), otherProcessEnv+"="+addr)
			out, err := cmd.CombinedOutput()
			if cmd.ProcessState == nil || cmd.ProcessState.ExitCode() != 3 {
				t.Fatalf("other process was served or did not run: %v\n%s", err, out)
			}
			if n := dialer.dials.Load(); n != 0 {
				t.Fatalf("relay opened %d tailnet connections for another process", n)
			}
			// The refusal must not stop the relay for this app.
			own := udpClient
			if proto == "tcp" {
				own = func(t testing.TB, addr string) net.Conn {
					conn, err := net.DialTimeout("tcp4", addr, time.Second)
					if err != nil {
						t.Fatal(err)
					}
					t.Cleanup(func() { conn.Close() })
					return conn
				}
			}
			conn := own(t, addr)
			conn.SetDeadline(time.Now().Add(time.Second))
			if _, err := conn.Write([]byte("ours")); err != nil {
				t.Fatal(err)
			}
			if tcp, ok := conn.(*net.TCPConn); ok {
				tcp.CloseWrite()
			}
			if n, err := conn.Read(make([]byte, 16)); n != 4 {
				t.Fatalf("own client got %d bytes: %v", n, err)
			}
		})
	}
}

// rawClient sends from a socket made the way the real clients make theirs, without Go's net package.
func rawClient(t *testing.T, family, sockType int, to netip.AddrPort) int {
	t.Helper()
	fd, err := syscall.Socket(family, sockType, 0)
	if err != nil {
		t.Skipf("socket: %v", err)
	}
	t.Cleanup(func() { syscall.Close(fd) })
	timeout := syscall.Timeval{Sec: 2}
	if err := syscall.SetsockoptTimeval(fd, syscall.SOL_SOCKET, syscall.SO_RCVTIMEO, &timeout); err != nil {
		t.Fatal(err)
	}
	var sa syscall.Sockaddr = &syscall.SockaddrInet4{Port: int(to.Port()), Addr: to.Addr().As4()}
	if family == syscall.AF_INET6 {
		sa = &syscall.SockaddrInet6{Port: int(to.Port()), Addr: to.Addr().As16()}
	}
	if sockType == syscall.SOCK_STREAM {
		if err := syscall.Connect(fd, sa); err != nil {
			t.Fatal(err)
		}
		if _, err := syscall.Write(fd, []byte("hello")); err != nil {
			t.Fatal(err)
		}
		if err := syscall.Shutdown(fd, syscall.SHUT_WR); err != nil {
			t.Fatal(err)
		}
	} else if err := syscall.Sendto(fd, []byte("hello"), 0, sa); err != nil {
		t.Fatal(err)
	}
	return fd
}

func TestRelayServesThisAppsSockets(t *testing.T) {
	for _, client := range []struct {
		name             string
		family, sockType int
		proto            string
	}{
		{"Java TCP, IPv4-mapped on an IPv6 socket", syscall.AF_INET6, syscall.SOCK_STREAM, "tcp"},
		{"native TCP", syscall.AF_INET, syscall.SOCK_STREAM, "tcp"},
		{"unbound UDP, as ENet", syscall.AF_INET, syscall.SOCK_DGRAM, "udp"},
		{"unbound dual-stack UDP", syscall.AF_INET6, syscall.SOCK_DGRAM, "udp"},
	} {
		t.Run(client.name, func(t *testing.T) {
			remote := udpEcho(t)
			if client.proto == "tcp" {
				remote = tcpEcho(t)
			}
			addr := netip.MustParseAddrPort(relayAddress(t, loopbackDialer{}, client.proto, remote, time.Second))
			fd := rawClient(t, client.family, client.sockType, addr)
			buf := make([]byte, 16)
			n, _, err := syscall.Recvfrom(fd, buf, 0)
			if err != nil || string(buf[:n]) != "hello" {
				t.Fatalf("echo = %q, %v", buf[:max(n, 0)], err)
			}
		})
	}
}

// After a client socket closes, its flow and pin linger and the port stays held during the linger; the flow it
// left behind must not stay open once the original socket is closed.
func TestUDPFlowEndsWithItsSocket(t *testing.T) {
	received := make(chan string, 4)
	remote, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	defer remote.Close()
	replyTo := make(chan netip.AddrPort, 4)
	go func() {
		buf := make([]byte, 64)
		for {
			n, from, err := remote.ReadFromUDPAddrPort(buf)
			if err != nil {
				return
			}
			replyTo <- from
			received <- string(buf[:n])
		}
	}()
	addr := relayAddress(t, loopbackDialer{}, "udp", remote.LocalAddr().String(), 5*time.Second)
	client, err := net.Dial("udp4", addr)
	if err != nil {
		t.Fatal(err)
	}
	port := client.LocalAddr().(*net.UDPAddr).Port
	client.Write([]byte("ours"))
	<-received
	flow := <-replyTo
	client.Close()

	// The same port, now held by another process: stand in for it with a socket the relay cannot see as ours.
	// A process that has no socket on the port gets the reply only if the relay still sends it.
	other := exec.Command("python3", "-I", "-c",
		"import socket,sys,time\ns=socket.socket(socket.AF_INET,socket.SOCK_DGRAM)\n"+
			"deadline=time.time()+10\n"+
			"while True:\n"+
			"    try:\n"+
			"        s.bind(('127.0.0.1',int(sys.argv[1])))\n"+
			"        break\n"+
			"    except OSError:\n"+
			"        if time.time()>=deadline: sys.exit(2)\n"+
			"        time.sleep(0.05)\n"+
			"s.settimeout(1)\ns.sendto(b'theirs',('127.0.0.1',int(sys.argv[2])))\nprint('ready',flush=True)\n"+
			"try: s.recv(64); sys.exit(0)\nexcept socket.timeout: sys.exit(3)",
		strconv.Itoa(port), strconv.Itoa(int(netip.MustParseAddrPort(addr).Port())))
	stdout, err := other.StdoutPipe()
	if err != nil {
		t.Fatal(err)
	}
	if err := other.Start(); err != nil {
		t.Skipf("python3: %v", err)
	}
	if _, err := io.ReadFull(stdout, make([]byte, 6)); err != nil {
		t.Fatal(err)
	}
	if _, err := remote.WriteToUDPAddrPort([]byte("secret"), flow); err != nil {
		t.Fatal(err)
	}
	other.Wait()
	if code := other.ProcessState.ExitCode(); code != 3 {
		t.Fatalf("the other process got the reply (exit %d)", code)
	}
	select {
	case got := <-received:
		t.Fatalf("the other process reached the host with %q", got)
	default:
	}
}

// Without the list of sockets nobody can be recognised, so nobody is served.
func TestOwnSocketLookupFailsClosed(t *testing.T) {
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	addr := netip.MustParseAddrPort(conn.LocalAddr().String())
	if _, ok := findOwnSocket(syscall.SOCK_DGRAM, addr, netip.AddrPort{}); !ok {
		t.Fatal("own socket not found")
	}
	var limit syscall.Rlimit
	if err := syscall.Getrlimit(syscall.RLIMIT_NOFILE, &limit); err != nil {
		t.Fatal(err)
	}
	// No new descriptor can be opened, so the directory cannot be read.
	none := syscall.Rlimit{Cur: 0, Max: limit.Max}
	if err := syscall.Setrlimit(syscall.RLIMIT_NOFILE, &none); err != nil {
		t.Fatal(err)
	}
	_, ok := findOwnSocket(syscall.SOCK_DGRAM, addr, netip.AddrPort{})
	if err := syscall.Setrlimit(syscall.RLIMIT_NOFILE, &limit); err != nil {
		t.Fatal(err)
	}
	if ok {
		t.Fatal("a socket was accepted although the list could not be read")
	}
}

// The app can reuse a port it used before after the linger ends: the pin refuses rebinding until then, so the new
// socket may get EADDRINUSE and the test retries the bind for up to 10 seconds.
func TestUDPFlowContinuesForThisAppsNewSocket(t *testing.T) {
	addr := relayAddress(t, loopbackDialer{}, "udp", udpEcho(t), 5*time.Second)
	target := net.UDPAddrFromAddrPort(netip.MustParseAddrPort(addr))
	var local *net.UDPAddr
	for range 2 {
		deadline := time.Now().Add(10 * time.Second)
		var conn *net.UDPConn
		for {
			var err error
			conn, err = net.DialUDP("udp4", local, target)
			if err == nil {
				break
			}
			if !errors.Is(err, syscall.EADDRINUSE) || time.Now().After(deadline) {
				t.Fatal(err)
			}
			time.Sleep(25 * time.Millisecond)
		}
		conn.SetDeadline(time.Now().Add(time.Second))
		if err := udpRoundTrip(conn, []byte("hello"), make([]byte, 16)); err != nil {
			t.Fatal(err)
		}
		local = conn.LocalAddr().(*net.UDPAddr)
		conn.Close()
	}
}

func waitUntil(t testing.TB, timeout time.Duration, what string, cond func() bool) time.Duration {
	t.Helper()
	start := time.Now()
	for {
		if cond() {
			return time.Since(start)
		}
		if time.Since(start) >= timeout {
			t.Fatalf("timed out after %s waiting for %s", timeout, what)
		}
		time.Sleep(5 * time.Millisecond)
	}
}

func pinnedCount() int {
	pinMu.Lock()
	defer pinMu.Unlock()
	return len(pinnedFDs)
}

func pinnedList() []int {
	pinMu.Lock()
	defer pinMu.Unlock()
	fds := make([]int, 0, len(pinnedFDs))
	for fd := range pinnedFDs {
		fds = append(fds, fd)
	}
	return fds
}

func pinOpen(fd int) bool {
	pinMu.Lock()
	defer pinMu.Unlock()
	_, ok := pinnedFDs[fd]
	return ok
}

func startUDPRelay(t testing.TB, d relayDialer, remote string, idle time.Duration) (*forwarder, string) {
	t.Helper()
	f, port, err := startForwarder(d, "udp", "127.0.0.1:0", remote, idle)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(f.close)
	return f, net.JoinHostPort("127.0.0.1", strconv.Itoa(port))
}

func relayFlowOf(f *forwarder, client netip.AddrPort) *udpFlow {
	f.udp.mu.Lock()
	defer f.udp.mu.Unlock()
	return f.udp.flows[client]
}

func relayFlowPin(f *forwarder, client netip.AddrPort) (ownSocket, bool) {
	f.udp.mu.Lock()
	defer f.udp.mu.Unlock()
	flow := f.udp.flows[client]
	if flow == nil {
		return ownSocket{}, false
	}
	return flow.pin, true
}

type capturedUDP struct {
	payload string
	from    netip.AddrPort
}

type udpCapture struct {
	conn *net.UDPConn
	got  chan capturedUDP
}

func newUDPCapture(t testing.TB) *udpCapture {
	t.Helper()
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	c := &udpCapture{conn: conn, got: make(chan capturedUDP, 16)}
	done := make(chan struct{})
	t.Cleanup(func() {
		conn.Close()
		<-done
	})
	go func() {
		defer close(done)
		buf := make([]byte, 128)
		for {
			n, from, err := conn.ReadFromUDPAddrPort(buf)
			if err != nil {
				return
			}
			c.got <- capturedUDP{payload: string(buf[:n]), from: from}
		}
	}()
	return c
}

func (c *udpCapture) addr() string { return c.conn.LocalAddr().String() }

func (c *udpCapture) next(t testing.TB, timeout time.Duration) capturedUDP {
	t.Helper()
	select {
	case g := <-c.got:
		return g
	case <-time.After(timeout):
		t.Fatalf("no datagram within %s", timeout)
		return capturedUDP{}
	}
}

func (c *udpCapture) waitFor(t testing.TB, payload string, timeout time.Duration) {
	t.Helper()
	deadline := time.After(timeout)
	for {
		select {
		case g := <-c.got:
			if g.payload == payload {
				return
			}
		case <-deadline:
			t.Fatalf("did not receive %q within %s", payload, timeout)
		}
	}
}

type stallingDialer struct {
	loopbackDialer
	armed   atomic.Bool
	entered chan struct{}
	release chan struct{}
	once    sync.Once
}

func newStallingDialer() *stallingDialer {
	return &stallingDialer{entered: make(chan struct{}, 1), release: make(chan struct{})}
}

func (d *stallingDialer) unblock() {
	d.once.Do(func() { close(d.release) })
}

func (d *stallingDialer) openPacket(ctx context.Context, addr string) (net.PacketConn, net.Addr, error) {
	if d.armed.Load() {
		select {
		case d.entered <- struct{}{}:
		default:
		}
		<-d.release
	}
	return d.loopbackDialer.openPacket(ctx, addr)
}

func TestUDPForwardRelaysDatagramSentBeforeCloseDuringOtherClientStall(t *testing.T) {
	remote := newUDPCapture(t)
	dialer := newStallingDialer()
	f, addr := startUDPRelay(t, dialer, remote.addr(), 30*time.Second)
	t.Cleanup(dialer.unblock)
	clientA, err := net.Dial("udp4", addr)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { clientA.Close() })
	if _, err := clientA.Write([]byte("hello")); err != nil {
		t.Fatal(err)
	}
	if got := remote.next(t, time.Second); got.payload != "hello" {
		t.Fatalf("first datagram = %q", got.payload)
	}
	aAddr := netip.MustParseAddrPort(clientA.LocalAddr().String())
	waitUntil(t, time.Second, "client A flow", func() bool { return relayFlowOf(f, aAddr) != nil })
	aPin, ok := relayFlowPin(f, aAddr)
	if !ok {
		t.Fatal("client A pin missing")
	}

	dialer.armed.Store(true)
	clientB, err := net.Dial("udp4", addr)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { clientB.Close() })
	if _, err := clientB.Write([]byte("stall")); err != nil {
		t.Fatal(err)
	}
	select {
	case <-dialer.entered:
	case <-time.After(time.Second):
		t.Fatal("openPacket for client B was not entered")
	}
	if _, err := clientA.Write([]byte("bye")); err != nil {
		t.Fatal(err)
	}
	clientA.Close()
	// Hold the other client's dial past the 3 s linger: A's flow must not end while its reader is blocked.
	time.Sleep(3500 * time.Millisecond)
	if !pinOpen(aPin.fd) {
		t.Fatal("client A flow ended while its reader was blocked by client B's dial")
	}
	dialer.unblock()
	remote.waitFor(t, "bye", 2*time.Second)
}

func TestUDPForwardLingerExcludesOtherClientStall(t *testing.T) {
	remote := newUDPCapture(t)
	dialer := newStallingDialer()
	f, addr := startUDPRelay(t, dialer, remote.addr(), 30*time.Second)
	t.Cleanup(dialer.unblock)
	clientA, err := net.Dial("udp4", addr)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := clientA.Write([]byte("hi")); err != nil {
		t.Fatal(err)
	}
	remote.next(t, time.Second)
	aAddr := netip.MustParseAddrPort(clientA.LocalAddr().String())
	waitUntil(t, time.Second, "flow", func() bool { return relayFlowOf(f, aAddr) != nil })
	pin, ok := relayFlowPin(f, aAddr)
	if !ok {
		t.Fatal("missing pin")
	}
	clientA.Close()
	// Wait past the 250 ms poll so receive has seen the socket close and started lingering.
	time.Sleep(400 * time.Millisecond)

	dialer.armed.Store(true)
	clientB, err := net.Dial("udp4", addr)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { clientB.Close() })
	if _, err := clientB.Write([]byte("stall")); err != nil {
		t.Fatal(err)
	}
	select {
	case <-dialer.entered:
	case <-time.After(time.Second):
		t.Fatal("openPacket for client B was not entered")
	}
	// Hold the stall past the 3 s linger: without excluding reader-blocked time, A's linger would expire.
	time.Sleep(3500 * time.Millisecond)
	dialer.unblock()
	time.Sleep(300 * time.Millisecond)
	if !pinOpen(pin.fd) {
		t.Fatal("lingering flow ended while its reader was blocked by another client's dial")
	}
	waitUntil(t, 5*time.Second, "linger release", func() bool {
		return relayFlowOf(f, aAddr) == nil && !pinOpen(pin.fd)
	})
}

func TestUDPForwardRefusesNeverSeenSocketThatClosesDuringStall(t *testing.T) {
	old := log.Writer()
	var buf bytes.Buffer
	var mu sync.Mutex
	log.SetOutput(lockedWriter{w: &buf, mu: &mu})
	t.Cleanup(func() { log.SetOutput(old) })

	remote := newUDPCapture(t)
	dialer := newStallingDialer()
	_, addr := startUDPRelay(t, dialer, remote.addr(), 30*time.Second)
	t.Cleanup(dialer.unblock)
	dialer.armed.Store(true)
	clientB, err := net.Dial("udp4", addr)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { clientB.Close() })
	if _, err := clientB.Write([]byte("stall")); err != nil {
		t.Fatal(err)
	}
	select {
	case <-dialer.entered:
	case <-time.After(time.Second):
		t.Fatal("openPacket was not entered")
	}
	ghost, err := net.Dial("udp4", addr)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := ghost.Write([]byte("ghost")); err != nil {
		t.Fatal(err)
	}
	ghost.Close()
	dialer.unblock()
	if got := remote.next(t, 2*time.Second); got.payload != "stall" {
		t.Fatalf("relayed = %q, want stall", got.payload)
	}
	select {
	case got := <-remote.got:
		t.Fatalf("never-seen socket was relayed: %q", got.payload)
	case <-time.After(400 * time.Millisecond):
	}
	mu.Lock()
	out := buf.String()
	mu.Unlock()
	if !strings.Contains(out, "refused a udp peer that is not this app") {
		t.Fatalf("refusal not logged: %q", out)
	}
}

const bindProbeScript = `import socket,sys
s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM)
print('ready',flush=True)
sys.stdin.readline()
try:
    s.bind(('127.0.0.1',int(sys.argv[1])))
except OSError:
    sys.exit(4)
s.settimeout(1)
s.sendto(b'theirs',('127.0.0.1',int(sys.argv[2])))
try:
    s.recv(64)
    sys.exit(0)
except socket.timeout:
    sys.exit(3)
`

func startBindProbe(t testing.TB, port, relayPort int) (*exec.Cmd, io.WriteCloser) {
	t.Helper()
	cmd := exec.Command("python3", "-I", "-c", bindProbeScript, strconv.Itoa(port), strconv.Itoa(relayPort))
	stdin, err := cmd.StdinPipe()
	if err != nil {
		t.Fatal(err)
	}
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		t.Fatal(err)
	}
	if err := cmd.Start(); err != nil {
		t.Skipf("python3: %v", err)
	}
	t.Cleanup(func() {
		stdin.Close()
		if cmd.ProcessState == nil {
			cmd.Process.Kill()
			cmd.Wait()
		}
	})
	if _, err := io.ReadFull(stdout, make([]byte, 6)); err != nil {
		t.Fatal(err)
	}
	return cmd, stdin
}

func TestUDPForwardPinsClientPortDuringLinger(t *testing.T) {
	baseline := pinnedCount()
	remote := newUDPCapture(t)
	f, addr := startUDPRelay(t, loopbackDialer{}, remote.addr(), 30*time.Second)
	client, err := net.Dial("udp4", addr)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := client.Write([]byte("hi")); err != nil {
		t.Fatal(err)
	}
	remote.next(t, time.Second)
	aAddr := netip.MustParseAddrPort(client.LocalAddr().String())
	relayAddr := netip.MustParseAddrPort(addr)
	waitUntil(t, time.Second, "flow", func() bool { return relayFlowOf(f, aAddr) != nil })

	during, duringIn := startBindProbe(t, int(aAddr.Port()), int(relayAddr.Port()))
	client.Close()
	if _, err := duringIn.Write([]byte("go\n")); err != nil {
		t.Fatal(err)
	}
	duringIn.Close()
	during.Wait()
	if code := during.ProcessState.ExitCode(); code != 4 {
		t.Fatalf("another process bound the port during linger (exit %d)", code)
	}

	waitUntil(t, 5*time.Second, "linger release", func() bool {
		return relayFlowOf(f, aAddr) == nil && pinnedCount() == baseline
	})
	after, afterIn := startBindProbe(t, int(aAddr.Port()), int(relayAddr.Port()))
	if _, err := afterIn.Write([]byte("go\n")); err != nil {
		t.Fatal(err)
	}
	afterIn.Close()
	after.Wait()
	if code := after.ProcessState.ExitCode(); code != 3 {
		t.Fatalf("after release probe exit %d, want 3 (bound, no relay, no reply)", code)
	}
	for {
		select {
		case got := <-remote.got:
			if got.payload == "theirs" {
				t.Fatal("relay forwarded another process's datagram after release")
			}
			continue
		default:
		}
		break
	}
}

func TestUDPFlowAndPinClose(t *testing.T) {
	t.Run("socket close", func(t *testing.T) {
		baseline := pinnedCount()
		remote := newUDPCapture(t)
		f, addr := startUDPRelay(t, loopbackDialer{}, remote.addr(), 30*time.Second)
		client, err := net.Dial("udp4", addr)
		if err != nil {
			t.Fatal(err)
		}
		if _, err := client.Write([]byte("hi")); err != nil {
			t.Fatal(err)
		}
		remote.next(t, time.Second)
		aAddr := netip.MustParseAddrPort(client.LocalAddr().String())
		waitUntil(t, time.Second, "flow", func() bool { return relayFlowOf(f, aAddr) != nil })
		pin, ok := relayFlowPin(f, aAddr)
		if !ok {
			t.Fatal("missing pin")
		}
		client.Close()
		waitUntil(t, 5*time.Second, "socket-close release", func() bool {
			return relayFlowOf(f, aAddr) == nil && !pinOpen(pin.fd) && pinnedCount() == baseline
		})
	})

	t.Run("idle timeout", func(t *testing.T) {
		baseline := pinnedCount()
		remote := newUDPCapture(t)
		f, addr := startUDPRelay(t, loopbackDialer{}, remote.addr(), 400*time.Millisecond)
		client, err := net.Dial("udp4", addr)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { client.Close() })
		if _, err := client.Write([]byte("hi")); err != nil {
			t.Fatal(err)
		}
		remote.next(t, time.Second)
		aAddr := netip.MustParseAddrPort(client.LocalAddr().String())
		waitUntil(t, time.Second, "flow", func() bool { return relayFlowOf(f, aAddr) != nil })
		pin, ok := relayFlowPin(f, aAddr)
		if !ok {
			t.Fatal("missing pin")
		}
		waitUntil(t, 2*time.Second, "idle release", func() bool {
			return relayFlowOf(f, aAddr) == nil && !pinOpen(pin.fd) && pinnedCount() == baseline
		})
	})

	t.Run("openPacket failure", func(t *testing.T) {
		baseline := pinnedCount()
		dialer := &packetFailDialer{}
		remote := newUDPCapture(t)
		f, addr := startUDPRelay(t, dialer, remote.addr(), 30*time.Second)
		client, err := net.Dial("udp4", addr)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { client.Close() })
		if _, err := client.Write([]byte("hi")); err != nil {
			t.Fatal(err)
		}
		aAddr := netip.MustParseAddrPort(client.LocalAddr().String())
		waitUntil(t, time.Second, "openPacket call", func() bool { return dialer.calls.Load() > 0 })
		waitUntil(t, time.Second, "pin released after openPacket failure", func() bool { return pinnedCount() == baseline })
		if relayFlowOf(f, aAddr) != nil {
			t.Fatal("flow exists after openPacket failure")
		}
		select {
		case got := <-remote.got:
			t.Fatalf("relayed after openPacket failure: %q", got.payload)
		case <-time.After(100 * time.Millisecond):
		}
	})

	t.Run("forwarder stop", func(t *testing.T) {
		baseline := pinnedCount()
		remote := newUDPCapture(t)
		f, addr := startUDPRelay(t, loopbackDialer{}, remote.addr(), 30*time.Second)
		client, err := net.Dial("udp4", addr)
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { client.Close() })
		if _, err := client.Write([]byte("hi")); err != nil {
			t.Fatal(err)
		}
		remote.next(t, time.Second)
		aAddr := netip.MustParseAddrPort(client.LocalAddr().String())
		waitUntil(t, time.Second, "flow", func() bool { return relayFlowOf(f, aAddr) != nil })
		pin, ok := relayFlowPin(f, aAddr)
		if !ok {
			t.Fatal("missing pin")
		}
		f.close()
		waitUntil(t, time.Second, "forwarder stop release", func() bool {
			return relayFlowOf(f, aAddr) == nil && !pinOpen(pin.fd) && pinnedCount() == baseline
		})
	})
}

type packetFailDialer struct {
	loopbackDialer
	calls atomic.Int32
}

func (d *packetFailDialer) openPacket(context.Context, string) (net.PacketConn, net.Addr, error) {
	d.calls.Add(1)
	return nil, nil, errors.New("openPacket failed")
}

func TestUDPSocketUsingTwoRelaysClosesBothFlows(t *testing.T) {
	baseline := pinnedCount()
	f1, addr1 := startUDPRelay(t, loopbackDialer{}, udpEcho(t), 30*time.Second)
	f2, addr2 := startUDPRelay(t, loopbackDialer{}, udpEcho(t), 30*time.Second)
	client, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	clientAddr := netip.MustParseAddrPort(client.LocalAddr().String())
	for _, addr := range []string{addr1, addr2} {
		target := netip.MustParseAddrPort(addr)
		if _, err := client.WriteToUDPAddrPort([]byte("hello"), target); err != nil {
			t.Fatal(err)
		}
		client.SetReadDeadline(time.Now().Add(time.Second))
		buf := make([]byte, 32)
		n, _, err := client.ReadFromUDPAddrPort(buf)
		if err != nil || string(buf[:n]) != "hello" {
			t.Fatalf("relay %s reply = %q, %v", addr, buf[:max(n, 0)], err)
		}
	}
	waitUntil(t, time.Second, "two flows", func() bool {
		return relayFlowOf(f1, clientAddr) != nil && relayFlowOf(f2, clientAddr) != nil
	})
	pin1, ok1 := relayFlowPin(f1, clientAddr)
	pin2, ok2 := relayFlowPin(f2, clientAddr)
	if !ok1 || !ok2 {
		t.Fatal("missing flow pin")
	}
	if pin1.fd == pin2.fd {
		t.Fatal("two relays share one pin")
	}
	client.Close()
	waitUntil(t, 5*time.Second, "both flows end", func() bool {
		return relayFlowOf(f1, clientAddr) == nil && relayFlowOf(f2, clientAddr) == nil &&
			!pinOpen(pin1.fd) && !pinOpen(pin2.fd) && pinnedCount() == baseline
	})
}

func TestUDPLookupReplacingFlowClosesOldPin(t *testing.T) {
	baseline := pinnedCount()
	remote := udpEcho(t)
	dialer := newStallingDialer()
	dialer.armed.Store(true)
	f, _ := startUDPRelay(t, dialer, remote, 30*time.Second)
	t.Cleanup(dialer.unblock)
	client, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { client.Close() })
	clientAddr := netip.MustParseAddrPort(client.LocalAddr().String())

	pinMu.Lock()
	results := make([]*udpFlow, 2)
	var wg sync.WaitGroup
	for i := range results {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			results[i] = f.udp.flow(dialer, clientAddr, remote)
		}(i)
	}
	// Both lookups pass openFlow while pinMu is held, then wait to pin the same socket.
	deadline := time.Now().Add(2 * time.Second)
	stack := make([]byte, 1<<20)
	for {
		n := runtime.Stack(stack, true)
		if strings.Count(string(stack[:n]), "pinOwnSocket") >= 2 {
			break
		}
		if time.Now().After(deadline) {
			pinMu.Unlock()
			t.Fatal("lookups did not both reach pinOwnSocket")
		}
		time.Sleep(5 * time.Millisecond)
	}
	if len(pinnedFDs) != baseline {
		pinMu.Unlock()
		t.Fatal("a pin was acquired while pinMu was held")
	}
	pinMu.Unlock()

	select {
	case <-dialer.entered:
	case <-time.After(2 * time.Second):
		t.Fatal("openPacket was not entered")
	}
	waitUntil(t, 2*time.Second, "second pin", func() bool { return pinnedCount() == baseline+2 })
	pinsBefore := pinnedList()
	dialer.unblock()
	wg.Wait()
	if results[0] == nil || results[1] == nil {
		t.Fatal("flow lookup returned nil")
	}
	if results[0] != results[1] {
		t.Fatal("lookups created different flows for one client")
	}
	waitUntil(t, time.Second, "one pin", func() bool { return pinnedCount() == baseline+1 })
	flowPin, ok := relayFlowPin(f, clientAddr)
	if !ok || !pinOpen(flowPin.fd) {
		t.Fatal("current pin is not registered")
	}
	closed := 0
	for _, fd := range pinsBefore {
		if fd == flowPin.fd {
			continue
		}
		if pinOpen(fd) {
			t.Fatalf("old pin %d stayed open after replacement", fd)
		}
		closed++
	}
	if closed == 0 {
		t.Fatal("no old pin was replaced")
	}
	f.close()
	waitUntil(t, time.Second, "replacement pin closed", func() bool { return pinnedCount() == baseline })
}

func udpFD(t testing.TB, conn *net.UDPConn) int {
	t.Helper()
	raw, err := conn.SyscallConn()
	if err != nil {
		t.Fatal(err)
	}
	var fd int
	if err := raw.Control(func(f uintptr) { fd = int(f) }); err != nil {
		t.Fatal(err)
	}
	return fd
}

func TestFindOwnSocketSkipsLowerPinAndStaleEntry(t *testing.T) {
	tmp, err := os.Open(os.DevNull)
	if err != nil {
		t.Fatal(err)
	}
	app, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		tmp.Close()
		t.Fatal(err)
	}
	t.Cleanup(func() { app.Close() })
	tmp.Close()

	appAddr := netip.MustParseAddrPort(app.LocalAddr().String())
	owner, pin, ok := pinOwnSocket(syscall.SOCK_DGRAM, appAddr)
	if !ok {
		t.Fatal("pinOwnSocket failed")
	}
	appFD := udpFD(t, app)
	if owner.fd != appFD {
		closePin(pin)
		t.Fatalf("owner fd = %d, want app fd %d", owner.fd, appFD)
	}
	if pin.fd >= appFD {
		closePin(pin)
		t.Skipf("pin fd %d is not lower than app fd %d", pin.fd, appFD)
	}
	found, ok := findOwnSocket(syscall.SOCK_DGRAM, appAddr, netip.AddrPort{})
	if !ok || found.fd != appFD {
		closePin(pin)
		t.Fatalf("findOwnSocket returned fd %d (ok=%v), want app fd %d, not lower pin fd %d", found.fd, ok, appFD, pin.fd)
	}
	closePin(pin)
	if pinOpen(pin.fd) {
		t.Fatal("stale pin entry remained after closePin")
	}

	next, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { next.Close() })
	nextAddr := netip.MustParseAddrPort(next.LocalAddr().String())
	nextFD := udpFD(t, next)
	if nextFD == pin.fd {
		found, ok = findOwnSocket(syscall.SOCK_DGRAM, nextAddr, netip.AddrPort{})
		if !ok || found.fd != nextFD {
			t.Fatalf("reused pin fd %d was refused: fd=%d ok=%v", nextFD, found.fd, ok)
		}
	}
}
