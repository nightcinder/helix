// Command probe starts a temporary-use tsnet node with browser sign-in, then measures TCP connect time.
package main

import (
	"context"
	"flag"
	"fmt"
	"log"
	"net"
	"os"
	"time"

	"golang.org/x/term"
	"tailscale.com/tsnet"
)

func main() {
	dir := flag.String("state-dir", "", "directory for the probe's persistent node state")
	target := flag.String("target", "", "tailnet HTTPS host:port")
	flag.Parse()
	if *dir == "" || *target == "" {
		flag.Usage()
		os.Exit(2)
	}
	if _, _, err := net.SplitHostPort(*target); err != nil {
		log.Fatal("target must be host:port")
	}
	for _, key := range []string{"TS_AUTHKEY", "TS_AUTH_KEY", "TS_CLIENT_SECRET", "TS_CLIENT_ID", "TS_ID_TOKEN", "TS_AUDIENCE"} {
		if os.Getenv(key) != "" {
			log.Fatalf("unset %s before using browser sign-in", key)
		}
	}
	if err := run(*dir, *target); err != nil {
		log.Fatal(err)
	}
}

func run(dir, target string) error {
	quiet := func(string, ...any) {}
	srv := &tsnet.Server{Dir: dir, Hostname: "helix-tsnet-probe", Ephemeral: false, Logf: quiet, UserLogf: quiet}
	defer srv.Close()
	client, err := srv.LocalClient()
	if err != nil {
		return err
	}

	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Minute)
	defer cancel()
	shownURL := ""
poll:
	for {
		status, err := client.StatusWithoutPeers(ctx)
		if err != nil {
			return err
		}
		switch status.BackendState {
		case "Running":
			break poll
		case "NeedsLogin":
			if !term.IsTerminal(int(os.Stdout.Fd())) {
				return fmt.Errorf("probe needs browser sign-in in an interactive terminal")
			}
			if status.AuthURL != "" && status.AuthURL != shownURL {
				fmt.Printf("Sign in at %s\n", status.AuthURL)
				shownURL = status.AuthURL
			}
		case "NeedsMachineAuth":
			return fmt.Errorf("probe needs tailnet device approval")
		}
		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(time.Second):
		}
	}

	for i := range 10 {
		dialCtx, cancel := context.WithTimeout(ctx, 5*time.Second)
		begin := time.Now()
		conn, err := srv.Dial(dialCtx, "tcp", target)
		elapsed := time.Since(begin)
		cancel()
		if err != nil {
			return fmt.Errorf("TCP connect: %w", err)
		}
		conn.Close()
		fmt.Printf("TCP connect %d: %s\n", i+1, elapsed.Round(time.Microsecond))
	}
	return nil
}
