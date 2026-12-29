package helixtsnet

import (
	"bytes"
	"context"
	"fmt"
	"io"
	"net"
	"net/netip"
	"sync"
	"syscall"
	"testing"
	"time"
)

type loopbackDialer struct {
	onPacket func(*net.UDPConn) net.PacketConn
}

func (loopbackDialer) dial(ctx context.Context, addr string) (net.Conn, error) {
	var d net.Dialer
	return d.DialContext(ctx, "tcp4", addr)
}

func (d loopbackDialer) openPacket(_ context.Context, addr string) (net.PacketConn, net.Addr, error) {
	target, err := net.ResolveUDPAddr("udp4", addr)
	if err != nil {
		return nil, nil, err
	}
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		return nil, nil, err
	}
	if d.onPacket != nil {
		return d.onPacket(conn), target, nil
	}
	return conn, target, nil
}

func tcpEcho(t *testing.T) string {
	t.Helper()
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	done := make(chan struct{})
	t.Cleanup(func() {
		listener.Close()
		<-done
	})
	go func() {
		defer close(done)
		conn, err := listener.Accept()
		if err == nil {
			defer conn.Close()
			// Respond after EOF to check that TCP half-closes survive the relay.
			body, err := io.ReadAll(conn)
			if err == nil {
				conn.Write(body)
			}
		}
	}()
	return listener.Addr().String()
}

func udpEcho(t testing.TB) string {
	t.Helper()
	conn, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	done := make(chan struct{})
	t.Cleanup(func() {
		conn.Close()
		<-done
	})
	go func() {
		defer close(done)
		buf := make([]byte, maxDatagram)
		for {
			n, addr, err := conn.ReadFromUDPAddrPort(buf)
			if err != nil {
				return
			}
			conn.WriteToUDPAddrPort(buf[:n], addr)
		}
	}()
	return conn.LocalAddr().String()
}

func relayAddress(t testing.TB, dialer relayDialer, proto, remote string, idle time.Duration) string {
	t.Helper()
	f, port, err := startForwarder(dialer, proto, "127.0.0.1:0", remote, idle)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(f.close)
	return fmt.Sprintf("127.0.0.1:%d", port)
}

func TestTCPForward(t *testing.T) {
	addr := relayAddress(t, loopbackDialer{}, "tcp", tcpEcho(t), time.Second)
	conn, err := net.DialTimeout("tcp4", addr, time.Second)
	if err != nil {
		t.Fatal(err)
	}
	defer conn.Close()
	conn.SetDeadline(time.Now().Add(time.Second))
	payload := []byte("TCP round trip")
	if _, err := conn.Write(payload); err != nil {
		t.Fatal(err)
	}
	if err := conn.(*net.TCPConn).CloseWrite(); err != nil {
		t.Fatal(err)
	}
	reply, err := io.ReadAll(conn)
	if err != nil || !bytes.Equal(reply, payload) {
		t.Fatalf("echo = %q, %v", reply, err)
	}
}

func udpClient(t testing.TB, addr string) net.Conn {
	t.Helper()
	conn, err := net.Dial("udp4", addr)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { conn.Close() })
	return conn
}

func udpRoundTrip(conn net.Conn, payload, reply []byte) error {
	if _, err := conn.Write(payload); err != nil {
		return err
	}
	n, err := conn.Read(reply)
	if err != nil {
		return err
	}
	if !bytes.Equal(reply[:n], payload) {
		return fmt.Errorf("got %x, want %x", reply[:n], payload)
	}
	return nil
}

func TestUDPForwardKeepsClientFlowsSeparate(t *testing.T) {
	flowPorts := make(chan int, 64)
	dialer := loopbackDialer{onPacket: func(c *net.UDPConn) net.PacketConn {
		flowPorts <- c.LocalAddr().(*net.UDPAddr).Port
		return c
	}}
	addr := relayAddress(t, dialer, "udp", udpEcho(t), time.Second)
	a, b := udpClient(t, addr), udpClient(t, addr)
	errs := make(chan error, 2)
	var wg sync.WaitGroup
	for i, client := range []net.Conn{a, b} {
		wg.Go(func() {
			client.SetDeadline(time.Now().Add(time.Second))
			for j := range 32 {
				if err := udpRoundTrip(client, []byte{byte(i), byte(j)}, make([]byte, 16)); err != nil {
					errs <- err
					return
				}
			}
		})
	}
	wg.Wait()
	close(errs)
	for err := range errs {
		t.Error(err)
	}
	if len(flowPorts) != 2 {
		t.Fatalf("opened %d tailnet sockets, want 2", len(flowPorts))
	}
	if <-flowPorts == <-flowPorts {
		t.Fatal("client flows share a tailnet source port")
	}
}

type trackedPacket struct {
	net.PacketConn
	done chan struct{}
	once sync.Once
}

func (p *trackedPacket) Close() error {
	err := p.PacketConn.Close()
	p.once.Do(func() { close(p.done) })
	return err
}

func TestUDPForwardEvictsIdleFlow(t *testing.T) {
	opened := make(chan *trackedPacket, 2)
	dialer := loopbackDialer{onPacket: func(c *net.UDPConn) net.PacketConn {
		p := &trackedPacket{PacketConn: c, done: make(chan struct{})}
		opened <- p
		return p
	}}
	addr := relayAddress(t, dialer, "udp", udpEcho(t), 30*time.Millisecond)
	client := udpClient(t, addr)
	client.SetDeadline(time.Now().Add(2 * time.Second))
	send := func() {
		t.Helper()
		if err := udpRoundTrip(client, []byte("hello"), make([]byte, 16)); err != nil {
			t.Fatal(err)
		}
	}
	send()
	first := <-opened
	select {
	case <-first.done:
	case <-time.After(time.Second):
		t.Fatal("idle flow did not close")
	}
	send()
	select {
	case next := <-opened:
		if next == first {
			t.Fatal("idle flow was reused")
		}
	default:
		t.Fatal("no new flow opened")
	}
}

// Media teardown must leave the pairing and clipboard listeners open.
func TestStopForwardLeavesOtherListenersOpen(t *testing.T) {
	remote := tcpEcho(t)
	first, mediaPort, err := startForwarder(loopbackDialer{}, "tcp", "127.0.0.1:0", remote, time.Second)
	if err != nil {
		t.Fatal(err)
	}
	second, pairingPort, err := startForwarder(loopbackDialer{}, "tcp", "127.0.0.1:0", remote, time.Second)
	if err != nil {
		first.close()
		t.Fatal(err)
	}
	active.Lock()
	active.forwards = map[relayKey]*forwarder{
		{protocol: "tcp", port: mediaPort}:   first,
		{protocol: "tcp", port: pairingPort}: second,
	}
	active.Unlock()
	t.Cleanup(StopForwards)

	StopForward("udp", mediaPort)
	StopForward("tcp", mediaPort)
	StopForward("tcp", mediaPort)
	rebound, err := net.Listen("tcp4", fmt.Sprintf("127.0.0.1:%d", mediaPort))
	if err != nil {
		t.Fatalf("media listener still active: %v", err)
	}
	rebound.Close()

	pairing, err := net.DialTimeout("tcp4", fmt.Sprintf("127.0.0.1:%d", pairingPort), time.Second)
	if err != nil {
		t.Fatalf("pairing listener was stopped along with media: %v", err)
	}
	pairing.Close()
}

func TestNotifyNetworkChangeWhenStoppedIsNoOp(t *testing.T) {
	// Must not panic or block when the node has not started.
	NotifyNetworkChange()
}

func TestTCPForwardEphemeralPortSupportsConcurrentStreams(t *testing.T) {
	listener, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { listener.Close() })
	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}
			go func(c net.Conn) {
				defer c.Close()
				body, err := io.ReadAll(c)
				if err == nil {
					c.Write(body)
				}
			}(conn)
		}
	}()

	f, port, err := startForwarder(loopbackDialer{}, "tcp", "127.0.0.1:0", listener.Addr().String(), time.Second)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(f.close)
	if port <= 0 {
		t.Fatalf("expected positive ephemeral port, got %d", port)
	}

	addr := fmt.Sprintf("127.0.0.1:%d", port)
	var wg sync.WaitGroup
	errs := make(chan error, 8)
	for i := range 8 {
		wg.Go(func() {
			conn, err := net.DialTimeout("tcp4", addr, time.Second)
			if err != nil {
				errs <- err
				return
			}
			defer conn.Close()
			conn.SetDeadline(time.Now().Add(time.Second))
			payload := []byte(fmt.Sprintf("stream-%d", i))
			if _, err := conn.Write(payload); err != nil {
				errs <- err
				return
			}
			if err := conn.(*net.TCPConn).CloseWrite(); err != nil {
				errs <- err
				return
			}
			reply, err := io.ReadAll(conn)
			if err != nil || !bytes.Equal(reply, payload) {
				errs <- fmt.Errorf("stream %d: got %q (%v), want %q", i, reply, err, payload)
			}
		})
	}
	wg.Wait()
	close(errs)
	for err := range errs {
		t.Error(err)
	}
}

func TestUDPForwardDropsRepliesDuringLinger(t *testing.T) {
	baseline := pinnedCount()
	remote, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.IPv4(127, 0, 0, 1)})
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { remote.Close() })
	f, port, err := startForwarder(loopbackDialer{}, "udp", "127.0.0.1:0", remote.LocalAddr().String(), 30*time.Second)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(f.close)
	client, err := net.Dial("udp4", fmt.Sprintf("127.0.0.1:%d", port))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { client.Close() })
	if _, err := client.Write([]byte("hi")); err != nil {
		t.Fatal(err)
	}
	remote.SetReadDeadline(time.Now().Add(time.Second))
	buf := make([]byte, 64)
	if _, from, err := remote.ReadFromUDPAddrPort(buf); err != nil {
		t.Fatal(err)
	} else {
		clientAddr := netip.MustParseAddrPort(client.LocalAddr().String())
		waitUntil(t, time.Second, "flow", func() bool { return relayFlowOf(f, clientAddr) != nil })
		pin, ok := relayFlowPin(f, clientAddr)
		if !ok {
			t.Fatal("missing pin")
		}
		client.Close()

		// Reply from the home peer while the original app socket is closed.
		time.Sleep(50 * time.Millisecond)
		if _, err := remote.WriteToUDPAddrPort([]byte("secret"), from); err != nil {
			t.Fatal(err)
		}
		time.Sleep(500 * time.Millisecond)
		if relayFlowOf(f, clientAddr) == nil {
			t.Fatal("flow ended before the linger timeout")
		}
		n, _, err := syscall.Recvfrom(pin.fd, buf, syscall.MSG_DONTWAIT)
		if err == nil {
			t.Fatalf("reply delivered during linger: %q", buf[:n])
		}
		if err != syscall.EAGAIN && err != syscall.EWOULDBLOCK {
			t.Fatalf("pin receive queue check: %v", err)
		}
		if !pinOpen(pin.fd) {
			t.Fatal("pin closed during linger")
		}
		// Let the flow end so the global pin count returns to its baseline before the next test.
		waitUntil(t, 5*time.Second, "linger end", func() bool { return pinnedCount() == baseline })
	}
}
