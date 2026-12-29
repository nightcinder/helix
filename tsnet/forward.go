package helixtsnet

import (
	"context"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/netip"
	"strconv"
	"strings"
	"sync"
	"syscall"
	"time"
)

type relayDialer interface {
	dial(context.Context, string) (net.Conn, error)
	openPacket(context.Context, string) (net.PacketConn, net.Addr, error)
}

type forwarder struct {
	ctx    context.Context
	cancel context.CancelFunc
	socket io.Closer
	wg     sync.WaitGroup
	udp    *udpRelay // set for UDP relays; lets tests inspect flows and pins

	refusedMu sync.Mutex
	refusedAt time.Time

	dialMu          sync.Mutex
	dialFailures    int64
	lastDialFailure string
}

const (
	refusalLogInterval = time.Minute
	homeCheckTimeout   = 5 * time.Second
	relayDialTimeout   = 10 * time.Second
)

// Reason classes reported to Kotlin and written to logcat without an address or host name.
const (
	RelayFailureRefusedPeer       = "refused_peer"
	RelayFailureNameNotFound      = "name_not_found"
	RelayFailureTimedOut          = "timed_out"
	RelayFailureConnectionRefused = "connection_refused"
	RelayFailureOther             = "other"
)

func classifyDialFailure(ctx context.Context, err error) string {
	if err == nil {
		return ""
	}
	if errors.Is(err, context.DeadlineExceeded) || errors.Is(ctx.Err(), context.DeadlineExceeded) {
		return RelayFailureTimedOut
	}
	var netErr net.Error
	if errors.As(err, &netErr) && netErr.Timeout() {
		return RelayFailureTimedOut
	}
	var dnsErr *net.DNSError
	if errors.As(err, &dnsErr) {
		if dnsErr.IsNotFound {
			return RelayFailureNameNotFound
		}
		if dnsErr.IsTimeout {
			return RelayFailureTimedOut
		}
	}
	if errors.Is(err, syscall.ECONNREFUSED) {
		return RelayFailureConnectionRefused
	}
	msg := strings.ToLower(err.Error())
	switch {
	case strings.Contains(msg, "no such host"),
		strings.Contains(msg, "name not found"),
		strings.Contains(msg, "nxdomain"),
		strings.Contains(msg, "not found in magicdns"):
		return RelayFailureNameNotFound
	case strings.Contains(msg, "timed out"),
		strings.Contains(msg, "timeout"),
		strings.Contains(msg, "deadline exceeded"):
		return RelayFailureTimedOut
	case strings.Contains(msg, "connection refused"),
		strings.Contains(msg, "econnrefused"):
		return RelayFailureConnectionRefused
	default:
		return RelayFailureOther
	}
}

func (f *forwarder) recordDialFailure(reason string) {
	f.dialMu.Lock()
	f.dialFailures++
	f.lastDialFailure = reason
	f.dialMu.Unlock()
}

func (f *forwarder) dialFailureStatus() (string, int64) {
	f.dialMu.Lock()
	defer f.dialMu.Unlock()
	return f.lastDialFailure, f.dialFailures
}

// CheckHome checks that remoteHost:remotePort accepts a TCP connection through the embedded node.
// It returns "" when it does, otherwise one of the RelayFailure reason classes. It takes at most 5 s.
func CheckHome(remoteHost string, remotePort int) string {
	active.Lock()
	srv, cli := active.server, active.client
	active.Unlock()
	if srv == nil {
		return RelayFailureOther
	}
	d := tailnetDialer{server: srv, client: cli}
	return checkHomeWith(homeCheckTimeout, d, remoteHost, remotePort)
}

func checkHomeWith(timeout time.Duration, d relayDialer, remoteHost string, remotePort int) string {
	if remoteHost == "" || remotePort < 1 || remotePort > 65535 {
		return RelayFailureOther
	}
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	defer cancel()
	reason := dialReason(ctx, d, net.JoinHostPort(remoteHost, strconv.Itoa(remotePort)))
	if reason != "" {
		log.Printf("helixtsnet: home relay check failed: %s", reason)
	}
	return reason
}

func dialReason(ctx context.Context, d relayDialer, remote string) string {
	conn, err := d.dial(ctx, remote)
	if err == nil {
		conn.Close()
		return ""
	}
	return classifyDialFailure(ctx, err)
}

// ForwardDialFailure returns the last dial failure reason class for the relay on protocol/port, or "".
func ForwardDialFailure(protocol string, port int) string {
	f := forwarderFor(protocol, port)
	if f == nil {
		return ""
	}
	reason, _ := f.dialFailureStatus()
	return reason
}

// ForwardDialFailureCount returns how many dial failures the relay on protocol/port has recorded.
func ForwardDialFailureCount(protocol string, port int) int64 {
	f := forwarderFor(protocol, port)
	if f == nil {
		return 0
	}
	_, count := f.dialFailureStatus()
	return count
}

func forwarderFor(protocol string, port int) *forwarder {
	active.Lock()
	defer active.Unlock()
	return active.forwards[relayKey{protocol, port}]
}

// logRefusal records that another process tried the relay, at most once per interval.
func (f *forwarder) logRefusal(proto string) {
	f.refusedMu.Lock()
	defer f.refusedMu.Unlock()
	if time.Since(f.refusedAt) < refusalLogInterval {
		return
	}
	f.refusedAt = time.Now()
	log.Printf("helixtsnet: refused a %s peer that is not this app: %s", proto, RelayFailureRefusedPeer)
}

func startForwarder(d relayDialer, proto, listen, remote string, idle time.Duration) (*forwarder, int, error) {
	ctx, cancel := context.WithCancel(context.Background())
	f := &forwarder{ctx: ctx, cancel: cancel}
	switch proto {
	case "tcp":
		l, err := net.Listen("tcp4", listen)
		if err != nil {
			cancel()
			return nil, 0, err
		}
		f.socket = l
		f.wg.Go(func() { f.serveTCP(d, l, remote) })
		return f, l.Addr().(*net.TCPAddr).Port, nil
	case "udp":
		l, err := net.ListenUDP("udp4", net.UDPAddrFromAddrPort(netip.MustParseAddrPort(listen)))
		if err != nil {
			cancel()
			return nil, 0, err
		}
		f.socket = l
		r := newUDPRelay(f, l, idle)
		f.udp = r
		f.wg.Go(func() { r.serve(d, remote) })
		return f, l.LocalAddr().(*net.UDPAddr).Port, nil
	default:
		cancel()
		return nil, 0, fmt.Errorf("unsupported relay protocol %q", proto)
	}
}

func (f *forwarder) close() {
	f.cancel()
	f.socket.Close()
	f.wg.Wait()
}

func (f *forwarder) serveTCP(d relayDialer, listener net.Listener, remote string) {
	for {
		local, err := listener.Accept()
		if err != nil {
			return
		}
		if !ownTCPPeer(local) {
			f.logRefusal("tcp")
			local.Close()
			continue
		}
		f.wg.Go(func() { f.copyTCP(d, local, remote) })
	}
}

func ownTCPPeer(conn net.Conn) bool {
	client, server := tcpAddrPort(conn.RemoteAddr()), tcpAddrPort(conn.LocalAddr())
	if !client.IsValid() || !server.IsValid() {
		return false
	}
	_, ok := findOwnSocket(syscall.SOCK_STREAM, client, server)
	return ok
}

func tcpAddrPort(addr net.Addr) netip.AddrPort {
	a, ok := addr.(*net.TCPAddr)
	if !ok {
		return netip.AddrPort{}
	}
	ip := a.AddrPort()
	return netip.AddrPortFrom(ip.Addr().Unmap(), ip.Port())
}

func (f *forwarder) copyTCP(d relayDialer, local net.Conn, remote string) {
	defer local.Close()
	ctx, cancel := context.WithTimeout(f.ctx, relayDialTimeout)
	peer, err := d.dial(ctx, remote)
	if err != nil {
		reason := classifyDialFailure(ctx, err)
		cancel()
		if f.ctx.Err() == nil {
			f.recordDialFailure(reason)
			log.Printf("helixtsnet: relay dial failed: %s", reason)
		}
		return
	}
	cancel()
	defer peer.Close()
	closeOnStop := context.AfterFunc(f.ctx, func() {
		local.Close()
		peer.Close()
	})
	defer closeOnStop()

	var copyDone sync.WaitGroup
	copyDone.Go(func() { copyHalf(peer, local) })
	copyHalf(local, peer)
	copyDone.Wait()
}

func copyHalf(dst, src net.Conn) {
	if _, err := io.Copy(dst, src); err == nil {
		if half, ok := dst.(interface{ CloseWrite() error }); ok {
			half.CloseWrite()
			return
		}
	}
	dst.Close()
}

type udpFlow struct {
	packet    net.PacketConn
	remote    net.Addr
	remoteKey netip.AddrPort
	last      time.Time
	owner     ownSocket // the app's original local socket, used to tell when it closed
	pin       ownSocket // duplicate descriptor that keeps the port ours while the flow lingers
}

type udpRelay struct {
	forwarder *forwarder
	listener  *net.UDPConn
	idle      time.Duration
	mu        sync.Mutex
	flows     map[netip.AddrPort]*udpFlow
}

const (
	maxDatagram      = 65535
	udpPollInterval  = 250 * time.Millisecond
	udpLingerTimeout = 3 * time.Second
)

func newUDPRelay(f *forwarder, listener *net.UDPConn, idle time.Duration) *udpRelay {
	return &udpRelay{forwarder: f, listener: listener, idle: idle, flows: make(map[netip.AddrPort]*udpFlow)}
}

func (r *udpRelay) serve(d relayDialer, remote string) {
	buf := make([]byte, maxDatagram)
	for {
		n, client, err := r.listener.ReadFromUDPAddrPort(buf)
		if err != nil {
			return
		}
		if flow := r.flow(d, client, remote); flow != nil {
			flow.packet.WriteTo(buf[:n], flow.remote)
		}
	}
}

// openFlow returns client's flow while its pin still verifies the socket, even after the original fd is closed.
// When the pin no longer verifies, the flow is retired so a new lookup can pin the current socket.
func (r *udpRelay) openFlow(client netip.AddrPort) *udpFlow {
	r.mu.Lock()
	defer r.mu.Unlock()
	flow := r.flows[client]
	if flow == nil {
		return nil
	}
	if sendsFrom(flow.pin.fd, syscall.SOCK_DGRAM, client) {
		flow.last = time.Now()
		return flow
	}
	delete(r.flows, client)
	flow.packet.Close()
	return nil
}

func (r *udpRelay) flow(d relayDialer, client netip.AddrPort, remote string) *udpFlow {
	if flow := r.openFlow(client); flow != nil {
		return flow
	}
	// A new source port, or one whose socket has closed: whoever sends from it now has to be this app.
	// Looked up without the lock, which the replies of every other flow need.
	owner, pin, ok := pinOwnSocket(syscall.SOCK_DGRAM, client)
	if !ok {
		r.forwarder.logRefusal("udp")
		return nil
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	if flow := r.flows[client]; flow != nil {
		oldPin := flow.pin
		flow.owner, flow.pin, flow.last = owner, pin, time.Now()
		closePin(oldPin)
		return flow
	}
	ctx, cancel := context.WithTimeout(r.forwarder.ctx, 2*time.Second)
	defer cancel()
	packet, peer, err := d.openPacket(ctx, remote)
	if err != nil {
		closePin(pin)
		return nil
	}
	flow := &udpFlow{
		packet: packet, remote: peer, remoteKey: udpAddrPort(peer), last: time.Now(), owner: owner, pin: pin,
	}
	r.flows[client] = flow
	r.forwarder.wg.Go(func() { r.receive(client, flow) })
	return flow
}

func (r *udpRelay) receive(client netip.AddrPort, flow *udpFlow) {
	defer func() {
		r.mu.Lock()
		if r.flows[client] == flow {
			delete(r.flows, client)
		}
		pin := flow.pin
		flow.pin = ownSocket{}
		closePin(pin)
		r.mu.Unlock()
		flow.packet.Close()
	}()
	stop := context.AfterFunc(r.forwarder.ctx, func() { flow.packet.Close() })
	defer stop()
	buf := make([]byte, maxDatagram)
	lingering := false
	var lingerLeft time.Duration
	var lingerAt time.Time
	// chargeLinger subtracts only time the reader could run, not time it spent waiting on r.mu while
	// another client's openPacket dial stalled.
	chargeLinger := func(now time.Time, waited time.Duration) bool {
		if !lingering {
			return false
		}
		if active := now.Sub(lingerAt) - waited; active > 0 {
			lingerLeft -= active
		}
		lingerAt = now
		return lingerLeft <= 0
	}
	startLinger := func(now time.Time) {
		lingering = true
		lingerLeft = udpLingerTimeout
		lingerAt = now
	}
	for {
		lockStart := time.Now()
		r.mu.Lock()
		waited := time.Since(lockStart)
		now := time.Now()
		if chargeLinger(now, waited) {
			r.mu.Unlock()
			return
		}
		idleDeadline := flow.last.Add(r.idle)
		if !now.Before(idleDeadline) {
			r.mu.Unlock()
			return
		}
		if !flow.owner.open() && !lingering {
			startLinger(now)
		}
		deadline := now.Add(udpPollInterval)
		if idleDeadline.Before(deadline) {
			deadline = idleDeadline
		}
		r.mu.Unlock()
		if err := flow.packet.SetReadDeadline(deadline); err != nil {
			return
		}
		n, sender, err := flow.packet.ReadFrom(buf)
		if e, ok := err.(net.Error); ok && e.Timeout() {
			continue
		}
		if err != nil {
			return
		}
		lockStart = time.Now()
		r.mu.Lock()
		waited = time.Since(lockStart)
		now = time.Now()
		if chargeLinger(now, waited) {
			r.mu.Unlock()
			return
		}
		if !flow.owner.open() {
			if !lingering {
				startLinger(now)
			}
			r.mu.Unlock()
			// The pin keeps the port bound until the linger ends; the reply is dropped because the original
			// descriptor is closed.
			continue
		}
		if udpAddrPort(sender) != flow.remoteKey {
			r.mu.Unlock()
			continue
		}
		flow.last = now
		r.mu.Unlock()
		if _, err := r.listener.WriteToUDPAddrPort(buf[:n], client); err != nil {
			return
		}
	}
}

func udpAddrPort(addr net.Addr) netip.AddrPort {
	if a, ok := addr.(*net.UDPAddr); ok {
		ip := a.AddrPort()
		return netip.AddrPortFrom(ip.Addr().Unmap(), ip.Port())
	}
	ip, _ := netip.ParseAddrPort(addr.String())
	return ip
}
