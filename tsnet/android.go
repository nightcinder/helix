//go:build android

package helixtsnet

// Use Tailscale's Android interface fallback when app sandbox restrictions deny
// net.Interfaces. It discovers UDP source addresses without a VPN or root.
import _ "tailscale.com/feature/androidbin"
