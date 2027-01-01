package main

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"github.com/miekg/dns"
	"golang.org/x/net/proxy"
)

// Exercise the Android generator's JSON against the pinned core. Only replace
// fixture addresses with ephemeral loopback peers; no public network required.
func TestLiveRoutingModes(t *testing.T) {
	raw, err := os.ReadFile("../../app/build/inbound-routing-fixtures/singbox-DIRECT-DIRECT.json")
	if os.IsNotExist(err) {
		t.Skip("generate with :app:testDebugUnitTest")
	}
	if err != nil {
		t.Fatal(err)
	}
	dir := t.TempDir()
	phone, lan, api := freeTCPPort(t), freeTCPPort(t), freeTCPPort(t)
	packet, err := net.ListenPacket("udp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	resolver := &dns.Server{PacketConn: packet, Handler: dns.HandlerFunc(func(w dns.ResponseWriter, q *dns.Msg) {
		r := new(dns.Msg).SetReply(q)
		h := dns.RR_Header{Name: q.Question[0].Name, Rrtype: q.Question[0].Qtype, Class: dns.ClassINET, Ttl: 20}
		if h.Rrtype == dns.TypeAAAA {
			r.Answer = []dns.RR{&dns.AAAA{Hdr: h, AAAA: net.IPv6loopback}}
		} else {
			r.Answer = []dns.RR{&dns.A{Hdr: h, A: net.IPv4(127, 0, 0, 1)}}
		}
		w.WriteMsg(r)
	})}
	go resolver.ActivateAndServe()
	defer resolver.Shutdown()
	config := strings.NewReplacer("20800", fmt.Sprint(phone), "20801", fmt.Sprint(api), "20802", fmt.Sprint(lan),
		"34567", fmt.Sprint(policyPeer(t, "proxy")), "127.0.0.1/32", "192.0.2.77/32",
		`"listen":"0.0.0.0"`, `"listen":"127.0.0.1"`).Replace(string(raw))
	var options map[string]any
	if err = json.Unmarshal([]byte(config), &options); err != nil {
		t.Fatal(err)
	}
	servers := options["dns"].(map[string]any)["servers"].([]any)
	servers[1] = map[string]any{"type": "udp", "tag": "dns-direct", "server": "127.0.0.1", "server_port": packet.LocalAddr().(*net.UDPAddr).Port}
	data, err := json.Marshal(options)
	if err != nil {
		t.Fatal(err)
	}
	path := filepath.Join(dir, "modes.json")
	if err = os.WriteFile(path, data, 0600); err != nil {
		t.Fatal(err)
	}
	t.Chdir(dir)
	instance, err := create(context.Background(), path, "")
	if err != nil {
		t.Fatal(err)
	}
	defer instance.Close()
	if err = instance.Start(); err != nil {
		t.Fatal(err)
	}

	client := http.Client{Timeout: 3 * time.Second}
	call := func(method, body string, status int) []byte {
		t.Helper()
		req, _ := http.NewRequest(method, fmt.Sprintf("http://127.0.0.1:%d/configs", api), strings.NewReader(body))
		req.Header.Set("Authorization", "Bearer mode-test")
		req.Header.Set("Content-Type", "application/json")
		res, err := client.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		b, _ := io.ReadAll(res.Body)
		if res.StatusCode != status {
			t.Fatalf("%s %d %s", method, res.StatusCode, b)
		}
		return b
	}
	check := func(name string) {
		t.Helper()
		var state struct {
			Mode  string
			Modes []string `json:"mode-list"`
		}
		if err := json.Unmarshal(call("GET", "", 200), &state); err != nil || state.Mode != name || len(state.Modes) != 9 {
			t.Fatalf("expected %s, got %+v (%v)", name, state, err)
		}
	}
	check("Direct")
	patch := func(name string) { t.Helper(); call("PATCH", fmt.Sprintf(`{"mode":"%s"}`, name), 204); check(name) }
	httpPeer := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { io.WriteString(w, "direct") }))
	defer httpPeer.Close()
	dial := func(port int, dest string) net.Conn {
		t.Helper()
		d, err := proxy.SOCKS5("tcp", fmt.Sprintf("127.0.0.1:%d", port), nil, &net.Dialer{Timeout: 3 * time.Second})
		if err != nil {
			t.Fatal(err)
		}
		conn, err := d.Dial("tcp", dest)
		if err != nil {
			t.Fatal(err)
		}
		return conn
	}
	get := func(conn net.Conn, host string) string {
		t.Helper()
		conn.SetDeadline(time.Now().Add(3 * time.Second))
		fmt.Fprintf(conn, "GET / HTTP/1.1\r\nHost: %s\r\n\r\n", host)
		res, err := http.ReadResponse(bufio.NewReader(conn), nil)
		if err != nil {
			return "reject"
		}
		defer res.Body.Close()
		body, _ := io.ReadAll(res.Body)
		return string(body)
	}
	dest := httpPeer.Listener.Addr().String()
	existing := dial(phone, dest)
	defer existing.Close()
	if get(existing, "blocked.example") != "direct" {
		t.Fatal("direct executed block rule")
	}
	udp := udpAssociation(t, phone, udpEcho(t))
	if string(udp([]byte("direct UDP"))) != "direct UDP" {
		t.Fatal("UDP failed")
	}
	patch("Global")
	if string(udp([]byte("existing UDP"))) != "existing UDP" {
		t.Fatal("existing UDP association moved or closed")
	}
	if get(existing, "blocked.example") != "direct" {
		t.Fatal("existing TCP stream moved or closed")
	}
	dnsCheck := func(port int, mode string, qtype uint16) {
		t.Helper()
		query := new(dns.Msg).SetQuestion("mode.test.", qtype)
		msg, _ := query.Pack()
		var response dns.Msg
		if err := response.Unpack(udpViaSocks(t, port, "192.0.2.53:53", msg)); err != nil || len(response.Answer) != 1 {
			t.Fatalf("dns %s: %v %v", mode, err, response.Answer)
		}
		var addr net.IP
		switch a := response.Answer[0].(type) {
		case *dns.A:
			addr = a.A
		case *dns.AAAA:
			addr = a.AAAA
		}
		_, fake4, _ := net.ParseCIDR("198.18.0.0/15")
		_, fake6, _ := net.ParseCIDR("fc00::/18")
		if mode == "Direct" && !addr.IsLoopback() || mode != "Direct" && !fake4.Contains(addr) && !fake6.Contains(addr) {
			t.Fatalf("%s dns result %v", mode, addr)
		}
	}
	names := []string{"Global", "Rule", "Direct"}
	for _, local := range names {
		for _, remote := range names {
			name := local
			if local != remote {
				name += "-" + remote
			}
			patch(name)
			for port, mode := range map[int]string{phone: local, lan: remote} {
				conn := dial(port, dest)
				got := get(conn, "blocked.example")
				conn.Close()
				want := map[string]string{"Direct": "direct", "Rule": "reject", "Global": "proxy"}[mode]
				if got != want {
					t.Fatalf("pair %s port %d: got %s want %s", name, port, got, want)
				}
				dnsCheck(port, mode, dns.TypeA)
				dnsCheck(port, mode, dns.TypeAAAA)
			}
		}
	}
	patch("Rule-Global")
	if err := instance.Close(); err != nil {
		t.Fatal(err)
	}
	restarted, err := create(context.Background(), path, "")
	if err != nil {
		t.Fatal(err)
	}
	defer restarted.Close()
	if err = restarted.Start(); err != nil {
		t.Fatal(err)
	}
	check("Direct")
}

func TestNoNodeDirect(t *testing.T) {
	raw, err := os.ReadFile("../../app/build/inbound-routing-fixtures/direct.json")
	if os.IsNotExist(err) {
		t.Skip("generate with :app:testDebugUnitTest")
	}
	if err != nil {
		t.Fatal(err)
	}
	dir := t.TempDir()
	t.Chdir(dir)
	phone := freeTCPPort(t)
	path := filepath.Join(dir, "direct.json")
	config := strings.NewReplacer("20800", fmt.Sprint(phone), "20801", fmt.Sprint(freeTCPPort(t))).Replace(string(raw))
	if err = os.WriteFile(path, []byte(config), 0600); err != nil {
		t.Fatal(err)
	}
	instance, err := create(context.Background(), path, "")
	if err != nil {
		t.Fatal(err)
	}
	defer instance.Close()
	if err = instance.Start(); err != nil {
		t.Fatal(err)
	}
	tcpViaSocks(t, phone, tcpEcho(t), []byte("no nodes"))
	if string(udpViaSocks(t, phone, udpEcho(t), []byte("no proxy"))) != "no proxy" {
		t.Fatal("direct UDP failed")
	}
	listener, err := net.Listen("tcp6", "[::1]:0")
	if err != nil {
		t.Log("IPv6 loopback unavailable", err)
		return
	}
	defer listener.Close()
	go func() {
		c, err := listener.Accept()
		if err == nil {
			defer c.Close()
			io.Copy(c, c)
		}
	}()
	tcpViaSocks(t, phone, listener.Addr().String(), []byte("IPv6 direct"))
}
