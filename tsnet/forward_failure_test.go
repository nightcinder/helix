package helixtsnet

import (
	"bytes"
	"context"
	"errors"
	"io"
	"log"
	"net"
	"os"
	"os/exec"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

type failingDialer struct {
	err   error
	dials atomic.Int32
}

func (d *failingDialer) dial(ctx context.Context, _ string) (net.Conn, error) {
	d.dials.Add(1)
	if d.err != nil {
		return nil, d.err
	}
	<-ctx.Done()
	return nil, ctx.Err()
}

func (d *failingDialer) openPacket(context.Context, string) (net.PacketConn, net.Addr, error) {
	return nil, nil, errors.New("not used")
}

func TestRelayDialFailureIsRecordedAndClassified(t *testing.T) {
	certErr := &net.DNSError{Err: "no such host", Name: "proxy.example.ts.net", IsNotFound: true}
	refused := &net.OpError{Op: "dial", Net: "tcp", Err: errors.New("connect: connection refused")}
	cases := []struct {
		name string
		err  error
		want string
	}{
		{"name not found", certErr, RelayFailureNameNotFound},
		{"connection refused", refused, RelayFailureConnectionRefused},
		{"other", errors.New("unexpected failure"), RelayFailureOther},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			dialer := &failingDialer{err: tc.err}
			f, port, err := startForwarder(dialer, "tcp", "127.0.0.1:0", "192.0.2.30:443", time.Second)
			if err != nil {
				t.Fatal(err)
			}
			t.Cleanup(f.close)
			active.Lock()
			if active.forwards == nil {
				active.forwards = make(map[relayKey]*forwarder)
			}
			active.forwards[relayKey{"tcp", port}] = f
			active.Unlock()
			t.Cleanup(func() {
				active.Lock()
				delete(active.forwards, relayKey{"tcp", port})
				active.Unlock()
			})

			client, err := net.DialTimeout("tcp4", f.socket.(*net.TCPListener).Addr().String(), time.Second)
			if err != nil {
				t.Fatal(err)
			}
			defer client.Close()
			client.SetDeadline(time.Now().Add(time.Second))
			if _, err := client.Read(make([]byte, 1)); err == nil {
				t.Fatal("relay left the refused connection open")
			}

			deadline := time.Now().Add(time.Second)
			for ForwardDialFailureCount("tcp", port) == 0 && time.Now().Before(deadline) {
				time.Sleep(5 * time.Millisecond)
			}
			if got := ForwardDialFailureCount("tcp", port); got != 1 {
				t.Fatalf("dial failure count = %d, want 1", got)
			}
			if got := ForwardDialFailure("tcp", port); got != tc.want {
				t.Fatalf("dial failure = %q, want %q", got, tc.want)
			}
		})
	}
}

func TestRelayDialTimeoutIsRecordedAsTimedOut(t *testing.T) {
	// The relay's own 10 s timeout is too long for a unit test; a cancelled parent still
	// classifies through classifyDialFailure and a short fake dial checks the timeout path.
	dialer := &failingDialer{}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Millisecond)
	defer cancel()
	reason := dialReason(ctx, dialer, "192.0.2.30:443")
	if reason != RelayFailureTimedOut {
		t.Fatalf("reason = %q, want %q", reason, RelayFailureTimedOut)
	}
}

func TestCheckHomeRepliesWithReasonClasses(t *testing.T) {
	cases := []struct {
		name string
		err  error
		want string
	}{
		{"ok", nil, ""},
		{"name not found", &net.DNSError{Err: "no such host", Name: "proxy.example.ts.net", IsNotFound: true}, RelayFailureNameNotFound},
		{"connection refused", errors.New("dial tcp 192.0.2.30:443: connect: connection refused"), RelayFailureConnectionRefused},
		{"other", errors.New("unexpected failure"), RelayFailureOther},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			var d relayDialer
			if tc.err == nil && tc.want == "" {
				listener, err := net.Listen("tcp4", "127.0.0.1:0")
				if err != nil {
					t.Fatal(err)
				}
				defer listener.Close()
				go func() {
					if c, err := listener.Accept(); err == nil {
						c.Close()
					}
				}()
				d = loopbackDialer{}
				// loopbackDialer needs a target; use a wrapper that ignores the request and connects to the listener.
				d = dialTo{addr: listener.Addr().String()}
			} else {
				d = &failingDialer{err: tc.err}
			}
			if got := checkHomeWith(time.Second, d, "proxy.example.ts.net", 443); got != tc.want {
				t.Fatalf("check = %q, want %q", got, tc.want)
			}
		})
	}
}

type dialTo struct {
	addr string
}

func (d dialTo) dial(ctx context.Context, _ string) (net.Conn, error) {
	var dialer net.Dialer
	return dialer.DialContext(ctx, "tcp4", d.addr)
}

func (d dialTo) openPacket(context.Context, string) (net.PacketConn, net.Addr, error) {
	return nil, nil, errors.New("not used")
}

func TestCheckHomeEndsAtTimeout(t *testing.T) {
	begin := time.Now()
	reason := checkHomeWith(40*time.Millisecond, &failingDialer{}, "proxy.example.ts.net", 443)
	if reason != RelayFailureTimedOut {
		t.Fatalf("reason = %q, want %q", reason, RelayFailureTimedOut)
	}
	if elapsed := time.Since(begin); elapsed > time.Second {
		t.Fatalf("check took %s, want about 40ms", elapsed)
	}
}

func TestRelayFailureLogHasNoAddressOrHost(t *testing.T) {
	old := log.Writer()
	var buf bytes.Buffer
	var mu sync.Mutex
	log.SetOutput(lockedWriter{w: &buf, mu: &mu})
	t.Cleanup(func() { log.SetOutput(old) })
	_ = checkHomeWith(50*time.Millisecond, &failingDialer{err: errors.New("dial tcp 192.0.2.30:443: connect: connection refused")}, "proxy.example.ts.net", 443)
	out := buf.String()
	if !strings.Contains(out, RelayFailureConnectionRefused) {
		t.Fatalf("log = %q, want reason class %q", out, RelayFailureConnectionRefused)
	}
	for _, forbidden := range []string{"192.0.2.30", "proxy.example.ts.net"} {
		if strings.Contains(out, forbidden) {
			t.Fatalf("log leaked %q: %q", forbidden, out)
		}
	}
}

type lockedWriter struct {
	w  io.Writer
	mu *sync.Mutex
}

func (l lockedWriter) Write(p []byte) (int, error) {
	l.mu.Lock()
	defer l.mu.Unlock()
	return l.w.Write(p)
}

func TestRefusedPeerIsLoggedOncePerMinuteAndDoesNotMarkHomeFailed(t *testing.T) {
	old := log.Writer()
	var buf bytes.Buffer
	var mu sync.Mutex
	log.SetOutput(lockedWriter{w: &buf, mu: &mu})
	t.Cleanup(func() { log.SetOutput(old) })

	dialer := countingDialer{dials: new(atomic.Int32)}
	f, port, err := startForwarder(dialer, "tcp", "127.0.0.1:0", tcpEcho(t), time.Second)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(f.close)
	active.Lock()
	if active.forwards == nil {
		active.forwards = make(map[relayKey]*forwarder)
	}
	active.forwards[relayKey{"tcp", port}] = f
	active.Unlock()
	t.Cleanup(func() {
		active.Lock()
		delete(active.forwards, relayKey{"tcp", port})
		active.Unlock()
	})

	addr := f.socket.(*net.TCPListener).Addr().String()
	for attempt := range 2 {
		cmd := exec.Command(os.Args[0], "tcp4")
		cmd.Env = append(os.Environ(), otherProcessEnv+"="+addr)
		out, err := cmd.CombinedOutput()
		if cmd.ProcessState == nil || cmd.ProcessState.ExitCode() != 3 {
			t.Fatalf("attempt %d: other process was served or did not run: %v\n%s", attempt+1, err, out)
		}
	}
	if got := dialer.dials.Load(); got != 0 {
		t.Fatalf("relay opened %d tailnet connections for another process", got)
	}
	if got := ForwardDialFailureCount("tcp", port); got != 0 {
		t.Fatalf("refused peer marked a relay dial failure (%d)", got)
	}
	if got := ForwardDialFailure("tcp", port); got != "" {
		t.Fatalf("refused peer recorded dial failure %q", got)
	}
	mu.Lock()
	out := buf.String()
	mu.Unlock()
	if got := strings.Count(out, "refused a tcp peer that is not this app"); got != 1 {
		t.Fatalf("refusal log count = %d, want 1; log = %q", got, out)
	}
	if !strings.Contains(out, RelayFailureRefusedPeer) {
		t.Fatalf("refusal log has no reason class %q: %q", RelayFailureRefusedPeer, out)
	}
	if strings.Contains(out, addr) || strings.Contains(out, "127.0.0.1") {
		t.Fatalf("refusal log leaked an address: %q", out)
	}
}

func TestCheckHomeWithoutStartedNodeAndBadAddressIsOther(t *testing.T) {
	if got := CheckHome("proxy.example.ts.net", 443); got != RelayFailureOther {
		t.Fatalf("without node: %q, want %q", got, RelayFailureOther)
	}
	if got := checkHomeWith(time.Second, &failingDialer{}, "", 443); got != RelayFailureOther {
		t.Fatalf("empty host: %q, want %q", got, RelayFailureOther)
	}
	if got := checkHomeWith(time.Second, &failingDialer{}, "proxy.example.ts.net", 0); got != RelayFailureOther {
		t.Fatalf("bad port: %q, want %q", got, RelayFailureOther)
	}
	if got := ForwardDialFailure("tcp", 65535); got != "" {
		t.Fatalf("unknown relay failure = %q", got)
	}
	if got := ForwardDialFailureCount("tcp", 65535); got != 0 {
		t.Fatalf("unknown relay failure count = %d", got)
	}
}
