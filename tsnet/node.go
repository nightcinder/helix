// Package helixtsnet binds a userspace Tailscale node and loopback relays for Helix.
package helixtsnet

import (
	"context"
	"errors"
	"net"
	"net/netip"
	"os"
	"strconv"
	"sync"
	"time"

	"golang.org/x/net/dns/dnsmessage"
	"tailscale.com/client/local"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/tsnet"
)

var active struct {
	sync.Mutex
	server   *tsnet.Server
	client   *local.Client
	forwards map[relayKey]*forwarder
}

// Start starts a persistent node. It initiates browser login if needed.
func Start(stateDir string, hostname string) error {
	active.Lock()
	defer active.Unlock()
	if active.server != nil {
		return nil
	}
	if stateDir != "" {
		if err := os.MkdirAll(stateDir, 0o700); err != nil {
			return err
		}
		// The backend's socket-stat logger resolves its directory separately from Server.Dir.
		previous, wasSet := os.LookupEnv("TS_LOGS_DIR")
		if err := os.Setenv("TS_LOGS_DIR", stateDir); err != nil {
			return err
		}
		defer func() {
			if wasSet {
				os.Setenv("TS_LOGS_DIR", previous)
			} else {
				os.Unsetenv("TS_LOGS_DIR")
			}
		}()
	}
	quiet := func(string, ...any) {}
	srv := &tsnet.Server{Dir: stateDir, Hostname: hostname, Ephemeral: false, Logf: quiet, UserLogf: quiet}
	client, err := srv.LocalClient() // Also calls Start.
	if err != nil {
		srv.Close()
		return err
	}
	active.server, active.client = srv, client
	return nil
}

// LoginURL returns the current browser sign-in URL, when one is available.
func LoginURL() string {
	status := nodeStatus()
	if status != nil && status.BackendState == "NeedsLogin" {
		return status.AuthURL
	}
	return ""
}

// State reports Stopped, Starting, NeedsLogin or Running.
func State() string {
	status := nodeStatus()
	if status == nil {
		return "Stopped"
	}
	switch status.BackendState {
	case "NeedsLogin", "Running", "Stopped":
		return status.BackendState
	default:
		return "Starting"
	}
}

func nodeStatus() *ipnstate.Status {
	active.Lock()
	defer active.Unlock()
	if active.client == nil {
		return nil
	}
	ctx, cancel := context.WithTimeout(context.Background(), time.Second)
	defer cancel()
	status, err := active.client.StatusWithoutPeers(ctx)
	if err != nil {
		return &ipnstate.Status{BackendState: "Starting"}
	}
	return status
}

type relayKey struct {
	protocol string
	port     int
}

// Forward binds an IPv4 loopback socket. Port 0 requests a free port.
func Forward(proto string, localPort int, remoteHost string, remotePort int) (int, error) {
	if localPort < 0 || localPort > 65535 || remotePort < 1 || remotePort > 65535 || remoteHost == "" {
		return 0, errors.New("invalid relay address or port")
	}
	active.Lock()
	defer active.Unlock()
	if active.server == nil {
		return 0, errors.New("tsnet node has not started")
	}
	d := tailnetDialer{server: active.server, client: active.client}
	listen := net.JoinHostPort("127.0.0.1", strconv.Itoa(localPort))
	remote := net.JoinHostPort(remoteHost, strconv.Itoa(remotePort))
	f, port, err := startForwarder(d, proto, listen, remote, 30*time.Second)
	if err == nil {
		if active.forwards == nil {
			active.forwards = make(map[relayKey]*forwarder)
		}
		active.forwards[relayKey{proto, port}] = f
	}
	return port, err
}

// StopForward closes one listener without interrupting pairing or other services.
func StopForward(protocol string, port int) {
	active.Lock()
	defer active.Unlock()
	key := relayKey{protocol, port}
	if relay := active.forwards[key]; relay != nil {
		relay.close()
		delete(active.forwards, key)
	}
}

// StopForwards releases all loopback listeners and any flows using them.
func StopForwards() {
	active.Lock()
	defer active.Unlock()
	stopForwards()
}

// NotifyNetworkChange nudges Tailscale's network monitor after an OS network transition
// (Wi-Fi <-> cellular, VPN up/down) so magicsock and DERP rebind promptly on Android
// where netlink route notifications are restricted.
func NotifyNetworkChange() {
	active.Lock()
	srv := active.server
	active.Unlock()
	if srv == nil {
		return
	}
	if sys := srv.Sys(); sys != nil {
		if mon, ok := sys.NetMon.GetOK(); ok && mon != nil {
			mon.InjectEvent()
		}
	}
}

func stopForwards() {
	for _, f := range active.forwards {
		f.close()
	}
	active.forwards = nil
}

// Stop stops the relays and node while preserving the node's identity on disk.
func Stop() {
	active.Lock()
	defer active.Unlock()
	stopForwards()
	if active.server != nil {
		active.server.Close()
		active.server, active.client = nil, nil
	}
}

type tailnetDialer struct {
	server *tsnet.Server
	client *local.Client
}

func (d tailnetDialer) dial(ctx context.Context, addr string) (net.Conn, error) {
	return d.server.Dial(ctx, "tcp", addr)
}

func (d tailnetDialer) openPacket(ctx context.Context, remote string) (net.PacketConn, net.Addr, error) {
	host, port, err := net.SplitHostPort(remote)
	if err != nil {
		return nil, nil, err
	}
	ip4, ip6 := d.server.TailscaleIPs()
	target, err := d.resolveUDP(ctx, host, ip4, ip6)
	if err != nil {
		return nil, nil, err
	}
	localIP := ip4
	if target.Is6() {
		localIP = ip6
	}
	if !localIP.IsValid() {
		return nil, nil, errors.New("no Tailscale address for the UDP destination's address family")
	}
	pc, err := d.server.ListenPacket("udp", netip.AddrPortFrom(localIP, 0).String())
	p, _ := strconv.ParseUint(port, 10, 16)
	return pc, net.UDPAddrFromAddrPort(netip.AddrPortFrom(target, uint16(p))), err
}

func (d tailnetDialer) resolveUDP(ctx context.Context, host string, ip4, ip6 netip.Addr) (netip.Addr, error) {
	if ip, err := netip.ParseAddr(host); err == nil {
		return ip.Unmap(), nil
	}
	queries := []struct {
		local netip.Addr
		kind  string
	}{{ip4, "A"}, {ip6, "AAAA"}}
	for _, query := range queries {
		if !query.local.IsValid() {
			continue
		}
		reply, _, err := d.client.QueryDNS(ctx, host, query.kind)
		if err != nil {
			continue
		}
		var msg dnsmessage.Message
		if err := msg.Unpack(reply); err != nil {
			continue
		}
		for _, answer := range msg.Answers {
			switch r := answer.Body.(type) {
			case *dnsmessage.AResource:
				if ip4.IsValid() {
					return netip.AddrFrom4(r.A), nil
				}
			case *dnsmessage.AAAAResource:
				if ip6.IsValid() {
					return netip.AddrFrom16(r.AAAA), nil
				}
			}
		}
	}
	return netip.Addr{}, errors.New("could not resolve the UDP destination through Tailscale DNS")
}
