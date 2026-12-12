package helixtsnet

import (
	"context"
	"fmt"
	"io"
	"net"
	"net/netip"
	"sync"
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
		f.wg.Go(func() { f.serveUDP(d, l, remote, idle) })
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
		f.wg.Go(func() { f.copyTCP(d, local, remote) })
	}
}

func (f *forwarder) copyTCP(d relayDialer, local net.Conn, remote string) {
	defer local.Close()
	ctx, cancel := context.WithTimeout(f.ctx, 10*time.Second)
	peer, err := d.dial(ctx, remote)
	cancel()
	if err != nil {
		return
	}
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
}

type udpRelay struct {
	forwarder *forwarder
	listener  *net.UDPConn
	idle      time.Duration
	mu        sync.Mutex
	flows     map[netip.AddrPort]*udpFlow
}

const maxDatagram = 65535

func (f *forwarder) serveUDP(d relayDialer, listener *net.UDPConn, remote string, idle time.Duration) {
	r := udpRelay{forwarder: f, listener: listener, idle: idle, flows: make(map[netip.AddrPort]*udpFlow)}
	buf := make([]byte, maxDatagram)
	for {
		n, client, err := listener.ReadFromUDPAddrPort(buf)
		if err != nil {
			return
		}
		if flow := r.flow(d, client, remote); flow != nil {
			flow.packet.WriteTo(buf[:n], flow.remote)
		}
	}
}

func (r *udpRelay) flow(d relayDialer, client netip.AddrPort, remote string) *udpFlow {
	r.mu.Lock()
	defer r.mu.Unlock()
	if flow := r.flows[client]; flow != nil {
		flow.last = time.Now()
		return flow
	}
	ctx, cancel := context.WithTimeout(r.forwarder.ctx, 2*time.Second)
	defer cancel()
	packet, peer, err := d.openPacket(ctx, remote)
	if err != nil {
		return nil
	}
	flow := &udpFlow{
		packet: packet, remote: peer, remoteKey: udpAddrPort(peer), last: time.Now(),
	}
	r.flows[client] = flow
	r.forwarder.wg.Go(func() { r.receive(client, flow) })
	return flow
}

func (r *udpRelay) receive(client netip.AddrPort, flow *udpFlow) {
	defer flow.packet.Close()
	defer func() {
		r.mu.Lock()
		if r.flows[client] == flow {
			delete(r.flows, client)
		}
		r.mu.Unlock()
	}()
	stop := context.AfterFunc(r.forwarder.ctx, func() { flow.packet.Close() })
	defer stop()
	buf := make([]byte, maxDatagram)
	for {
		r.mu.Lock()
		deadline := flow.last.Add(r.idle)
		if time.Until(deadline) <= 0 {
			delete(r.flows, client)
			r.mu.Unlock()
			return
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
		if udpAddrPort(sender) == flow.remoteKey {
			r.mu.Lock()
			flow.last = time.Now()
			r.mu.Unlock()
			if _, err := r.listener.WriteToUDPAddrPort(buf[:n], client); err != nil {
				return
			}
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
