package helixtsnet

import (
	"log"
	"net/netip"
	"os"
	"strconv"
	"syscall"
)

// The relays end in the home network, and Android lets every installed app connect to a loopback port. Everything
// Helix sends through them is sent by this process (OkHttp and moonlight-common-c), so a relay serves a peer only
// when the peer's socket is one of this process's own. Another process cannot fake that: the kernel gives one
// socket to a connection's address pair, and none of Helix's UDP sockets lets a second one share its port.

// ownSocket is an open socket of this process. The inode tells it apart from a later file with the same number.
type ownSocket struct {
	fd    int
	inode uint64
}

// open reports whether the socket is still this process's.
func (s ownSocket) open() bool {
	var st syscall.Stat_t
	return syscall.Fstat(s.fd, &st) == nil && uint64(st.Ino) == s.inode
}

// findOwnSocket looks for this process's socket of the given type that sends from client. A server address that is
// not the zero value must also be the socket's peer. Every error means "not found", so the relay stays closed.
func findOwnSocket(sockType int, client, server netip.AddrPort) (ownSocket, bool) {
	entries, err := os.ReadDir("/proc/self/fd")
	if err != nil {
		log.Printf("helixtsnet: cannot list own sockets, relay refuses everyone: %v", err)
		return ownSocket{}, false
	}
	for _, entry := range entries {
		fd, err := strconv.Atoi(entry.Name())
		if err != nil || !sendsFrom(fd, sockType, client) {
			continue
		}
		if server.IsValid() {
			peer, err := syscall.Getpeername(fd)
			if err != nil || sockaddrPort(peer) != server {
				continue
			}
		}
		var st syscall.Stat_t
		if syscall.Fstat(fd, &st) == nil {
			return ownSocket{fd: fd, inode: uint64(st.Ino)}, true
		}
	}
	return ownSocket{}, false
}

func sendsFrom(fd, sockType int, client netip.AddrPort) bool {
	got, err := syscall.GetsockoptInt(fd, syscall.SOL_SOCKET, syscall.SO_TYPE)
	if err != nil || got != sockType {
		return false
	}
	local, err := syscall.Getsockname(fd)
	if err != nil {
		return false
	}
	addr := sockaddrPort(local)
	if addr.Port() != client.Port() {
		return false
	}
	switch local.(type) {
	case *syscall.SockaddrInet4:
		// An unbound UDP sender reads as the wildcard address.
		return addr.Addr() == client.Addr() || addr.Addr().IsUnspecified()
	case *syscall.SockaddrInet6:
		if addr.Addr() == client.Addr() {
			return true
		}
		// The IPv6 wildcard covers IPv4 only on a dual-stack socket.
		v6only, err := syscall.GetsockoptInt(fd, syscall.IPPROTO_IPV6, syscall.IPV6_V6ONLY)
		return addr.Addr().IsUnspecified() && err == nil && v6only == 0
	default:
		return false
	}
}

// sockaddrPort gives the zero value for a socket that is not IP. An IPv4-mapped address (Java) comes back as IPv4.
func sockaddrPort(sa syscall.Sockaddr) netip.AddrPort {
	switch a := sa.(type) {
	case *syscall.SockaddrInet4:
		return netip.AddrPortFrom(netip.AddrFrom4(a.Addr), uint16(a.Port))
	case *syscall.SockaddrInet6:
		return netip.AddrPortFrom(netip.AddrFrom16(a.Addr).Unmap(), uint16(a.Port))
	default:
		return netip.AddrPort{}
	}
}
