package helixtsnet

import (
	"fmt"
	"slices"
	"syscall"
	"testing"
	"time"
)

// BenchmarkUDP compares a direct loopback echo with the same echo through the relay.
// Packet rate is paced in 1 ms batches. CPU time covers the full benchmark process,
// including sender/receiver, echo server, and the relay when enabled.
func BenchmarkUDP(b *testing.B) {
	for _, rate := range []int{1000, 10000} {
		for _, relay := range []bool{false, true} {
			name := "direct"
			if relay {
				name = "relay"
			}
			b.Run(fmt.Sprintf("%dpps/%s", rate, name), func(b *testing.B) {
				addr := udpEcho(b)
				if relay {
					addr = relayAddress(b, loopbackDialer{}, "udp", addr, 30*time.Second)
				}
				conn := udpClient(b, addr)
				payload := make([]byte, 1200)
				reply := make([]byte, len(payload))
				if err := conn.SetDeadline(time.Now().Add(2 * time.Second)); err != nil {
					b.Fatal(err)
				}
				if err := udpRoundTrip(conn, payload, reply); err != nil {
					b.Fatal(err)
				}
				paceTime := time.Duration(b.N) * time.Second / time.Duration(rate)
				if err := conn.SetDeadline(time.Now().Add(paceTime + 5*time.Second)); err != nil {
					b.Fatal(err)
				}
				samples := make([]time.Duration, b.N)
				packetsPerBatch := rate / 1000
				b.SetBytes(int64(2 * len(payload)))
				b.ResetTimer()
				begin := time.Now()
				startCPU := processCPU(b)
				var total time.Duration
				for i := range b.N {
					if i%packetsPerBatch == 0 {
						time.Sleep(time.Until(begin.Add(time.Duration(i/packetsPerBatch) * time.Millisecond)))
					}
					before := time.Now()
					if err := udpRoundTrip(conn, payload, reply); err != nil {
						b.Fatal(err)
					}
					samples[i] = time.Since(before)
					total += samples[i]
				}
				elapsed := time.Since(begin)
				cpu := processCPU(b) - startCPU
				b.StopTimer()
				slices.Sort(samples)
				b.ReportMetric(float64(b.N)/elapsed.Seconds(), "packets/s")
				b.ReportMetric(float64(total.Nanoseconds())/1000/float64(b.N), "mean-us/RTT")
				b.ReportMetric(float64(samples[(b.N-1)*95/100].Nanoseconds())/1000, "p95-us/RTT")
				b.ReportMetric(float64(cpu.Microseconds())/1000/elapsed.Seconds(), "CPU-ms/s")
			})
		}
	}
}

func processCPU(b *testing.B) time.Duration {
	var usage syscall.Rusage
	if err := syscall.Getrusage(syscall.RUSAGE_SELF, &usage); err != nil {
		b.Fatal(err)
	}
	return time.Duration(usage.Utime.Nano() + usage.Stime.Nano())
}
