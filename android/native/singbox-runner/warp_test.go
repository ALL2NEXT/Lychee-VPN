package main

import (
	"bytes"
	"context"
	"crypto/tls"
	"net"
	"net/http"
	"net/http/httptest"
	"os"
	"strings"
	"testing"
	"time"

	box "github.com/sagernet/sing-box"
	"github.com/sagernet/sing-box/option"
)

// The synthetic Kotlin fixture registers the same ephemeral key on both sides.
// Use it as the local server identity to exercise the generated SPKI pin.
func TestWarpHTTP2Connect(t *testing.T) {
	const path = "../../app/build/singbox-config-fixtures/warp-generated.json"
	if _, err := os.Stat(path); os.IsNotExist(err) {
		t.Skip("run :app:testDebugUnitTest first")
	}
	ctx := runnerContext(context.Background(), t.TempDir())
	options, err := loadConfig(ctx, path)
	if err != nil {
		t.Fatal(err)
	}
	endpoint := options.Endpoints[0].Options.(*option.MASQUEClientEndpointOptions)
	cert, err := tls.X509KeyPair([]byte(strings.Join(endpoint.TLS.ClientCertificate, "\n")), []byte(strings.Join(endpoint.TLS.ClientKey, "\n")))
	if err != nil {
		t.Fatal(err)
	}
	received := make(chan struct{}, 1)
	server := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.ProtoMajor != 2 || r.Method != http.MethodConnect || r.Host != "cloudflareaccess.com:443" ||
			r.Header.Get("Cf-Connect-Proto") != "cf-connect-ip" || r.Header.Get("Pq-Enabled") != "false" {
			t.Error("unexpected WARP CONNECT request")
		}
		if !bytes.Equal(r.TLS.PeerCertificates[0].Raw, cert.Certificate[0]) {
			t.Error("unexpected WARP client certificate")
		}
		w.WriteHeader(http.StatusOK)
		w.(http.Flusher).Flush()
		select {
		case received <- struct{}{}:
		default:
		}
		<-r.Context().Done()
	}))
	server.EnableHTTP2 = true
	server.TLS = &tls.Config{Certificates: []tls.Certificate{cert}, ClientAuth: tls.RequireAnyClientCert}
	server.StartTLS()
	defer server.Close()
	endpoint.Server = "127.0.0.1"
	endpoint.ServerPort = uint16(server.Listener.Addr().(*net.TCPAddr).Port)
	endpoint.OnDemand = false
	options.Inbounds = nil
	instance, err := box.New(box.Options{Context: ctx, Options: options})
	if err != nil {
		t.Fatal(err)
	}
	defer instance.Close()
	if err := instance.Start(); err != nil {
		t.Fatal(err)
	}
	select {
	case <-received:
	case <-time.After(10 * time.Second):
		t.Fatal("WARP CONNECT timed out")
	}
}
