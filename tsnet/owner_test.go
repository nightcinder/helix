package helixtsnet

import (
	"context"
	"io"
	"net"
	"net/netip"
	"os"
	"os/exec"
	"strconv"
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

// A closed client frees its port for any app, so the flow it left behind must not stay open for that port.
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
		"import socket,sys\ns=socket.socket(socket.AF_INET,socket.SOCK_DGRAM)\ns.bind(('127.0.0.1',int(sys.argv[1])))\n"+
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

// The system can give the app a port it used before; the new socket has to work at once.
func TestUDPFlowContinuesForThisAppsNewSocket(t *testing.T) {
	addr := relayAddress(t, loopbackDialer{}, "udp", udpEcho(t), 5*time.Second)
	target := net.UDPAddrFromAddrPort(netip.MustParseAddrPort(addr))
	var local *net.UDPAddr
	for range 2 {
		conn, err := net.DialUDP("udp4", local, target)
		if err != nil {
			t.Fatal(err)
		}
		conn.SetDeadline(time.Now().Add(time.Second))
		if err := udpRoundTrip(conn, []byte("hello"), make([]byte, 16)); err != nil {
			t.Fatal(err)
		}
		local = conn.LocalAddr().(*net.UDPAddr)
		conn.Close()
	}
}
