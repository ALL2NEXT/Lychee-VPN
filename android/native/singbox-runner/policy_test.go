package main

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"golang.org/x/net/proxy"
)

// Each local SOCKS peer answers HTTP itself. No public test URL, VPN or remote node is needed.
func policyPeer(t *testing.T, name string) int {
	t.Helper()
	l, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { l.Close() })
	go func() {
		for {
			c, err := l.Accept()
			if err != nil {
				return
			}
			go func() {
				defer c.Close()
				c.SetDeadline(time.Now().Add(5 * time.Second))
				r := bufio.NewReader(c)
				skip := func(n int) bool { _, err := io.CopyN(io.Discard, r, int64(n)); return err == nil }
				if !skip(1) {
					return
				}
				n, _ := r.ReadByte()
				if !skip(int(n)) {
					return
				}
				c.Write([]byte{5, 0})
				if !skip(3) {
					return
				}
				kind, _ := r.ReadByte()
				switch kind {
				case 1:
					skip(4)
				case 3:
					size, _ := r.ReadByte()
					skip(int(size))
				case 4:
					skip(16)
				default:
					return
				}
				if !skip(2) {
					return
				}
				c.Write([]byte{5, 0, 0, 1, 127, 0, 0, 1, 0, 80})
				req, err := http.ReadRequest(r)
				if err != nil {
					return
				}
				if req.Method == http.MethodHead {
					time.Sleep(5 * time.Millisecond)
					io.WriteString(c, "HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n")
				} else {
					fmt.Fprintf(c, "HTTP/1.1 200 OK\r\nContent-Length: %d\r\nConnection: close\r\n\r\n%s", len(name), name)
				}
			}()
		}
	}()
	return l.Addr().(*net.TCPAddr).Port
}

func TestGeneratedPoliciesLive(t *testing.T) {
	raw, err := os.ReadFile("../../app/build/policy-fixtures/session.json")
	if os.IsNotExist(err) {
		t.Skip("generate with :app:testDebugUnitTest")
	}
	if err != nil {
		t.Fatal(err)
	}
	directory := t.TempDir()
	path := filepath.Join(directory, "policies.json")
	api, socks := freeTCPPort(t), freeTCPPort(t)
	config := string(raw)
	for old, port := range map[string]int{"20100": api, "20101": policyPeer(t, "Japan"), "20102": policyPeer(t, "Hong Kong"), "20103": socks} {
		config = strings.ReplaceAll(config, old, fmt.Sprint(port))
	}
	if err := os.WriteFile(path, []byte(config), 0600); err != nil {
		t.Fatal(err)
	}
	if err := validate(path, directory); err != nil {
		t.Fatal(err)
	}
	t.Chdir(directory)
	instance, err := create(context.Background(), path, "")
	if err != nil {
		t.Fatal(err)
	}
	defer instance.Close()
	tracker := new(officialTracker)
	instance.Router().AppendTracker(tracker)
	if err := instance.Start(); err != nil {
		t.Fatal(err)
	}
	client := http.Client{Timeout: 3 * time.Second, Transport: &http.Transport{DisableKeepAlives: true}}
	call := func(method, tag, body string, status int) []byte {
		t.Helper()
		req, _ := http.NewRequest(method, fmt.Sprintf("http://127.0.0.1:%d/proxies%s", api, tag), strings.NewReader(body))
		req.Header.Set("Authorization", "Bearer test-secret")
		req.Header.Set("Content-Type", "application/json")
		res, err := client.Do(req)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		data, _ := io.ReadAll(res.Body)
		if res.StatusCode != status {
			t.Fatalf("%s %s: %d %s", method, tag, res.StatusCode, data)
		}
		return data
	}
	type entry struct {
		Now     string
		History []struct{ Delay int }
	}
	state := func() map[string]entry {
		var data struct{ Proxies map[string]entry }
		if err := json.Unmarshal(call("GET", "", "", 200), &data); err != nil {
			t.Fatal(err)
		}
		return data.Proxies
	}
	deadline := time.Now().Add(5 * time.Second)
	for {
		p := state()
		if p["proxy"].Now != "policy-country-JP" || p["policy-country-JP"].Now != "official-a" {
			t.Fatalf("wrong selectors: %v", p)
		}
		if p["policy-manual"].Now != "policy-auto" {
			t.Fatalf("global group did not start on its automatic branch: %v", p)
		}
		if p["policy-auto"].Now != "" && len(p["official-a"].History) > 0 && len(p["node-b"].History) > 0 {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("no URLTest results: %v", p)
		}
		time.Sleep(30 * time.Millisecond)
	}
	d, err := proxy.SOCKS5("tcp", fmt.Sprintf("127.0.0.1:%d", socks), nil, &net.Dialer{Timeout: 3 * time.Second})
	if err != nil {
		t.Fatal(err)
	}
	check := func(domain, want string) {
		t.Helper()
		conn, err := d.Dial("tcp", domain+":80")
		if err != nil {
			t.Fatal(err)
		}
		defer conn.Close()
		conn.SetDeadline(time.Now().Add(4 * time.Second))
		fmt.Fprintf(conn, "GET / HTTP/1.1\r\nHost: %s\r\nConnection: close\r\n\r\n", domain)
		res, err := http.ReadResponse(bufio.NewReader(conn), nil)
		if err != nil {
			t.Fatal(err)
		}
		defer res.Body.Close()
		body, _ := io.ReadAll(res.Body)
		if string(body) != want {
			t.Fatalf("%s: got %s, want %s", domain, body, want)
		}
	}
	check("hk.example", "Hong Kong")
	if up, _ := tracker.snapshot(); up != 0 {
		t.Fatal("charged local traffic")
	}
	check("jp.example", "Japan")
	check("default.example", "Japan")
	if up, _ := tracker.snapshot(); up == 0 {
		t.Fatal("official traffic missing")
	}
	call("PUT", "/policy-country-HK", "{\"name\":\"node-b\"}", 204)
	call("PUT", "/proxy", "{\"name\":\"policy-country-HK\"}", 204)
	check("default.example", "Hong Kong")
	check("jp.example", "Japan")
	call("PUT", "/policy-country-JP", "{\"name\":\"policy-country-JP-auto\"}", 204)
	call("PUT", "/proxy", "{\"name\":\"policy-country-JP\"}", 204)
	check("default.example", "Japan")
	if p := state(); p["policy-country-JP"].Now != "policy-country-JP-auto" || p["policy-country-JP-auto"].Now != "official-a" {
		t.Fatalf("country URLTest selection not reflected: %v", p)
	}
	call("PUT", "/policy-manual", "{\"name\":\"official-a\"}", 204)
	call("PUT", "/proxy", "{\"name\":\"policy-manual\"}", 204)
	check("default.example", "Japan")
	call("PUT", "/policy-manual", "{\"name\":\"node-b\"}", 204)
	check("default.example", "Hong Kong")
	call("PUT", "/proxy", "{\"name\":\"direct\"}", 400)
	if state()["policy-manual"].Now != "node-b" {
		t.Fatal("wrong live selection")
	}
}
