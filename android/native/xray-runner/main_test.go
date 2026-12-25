package main

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"testing"
	"time"

	"github.com/xtls/xray-core/app/observatory"
	"github.com/xtls/xray-core/core"
)

func TestValidationBuildsWithoutStartingRuntime(t *testing.T) {
	path := filepath.Join(t.TempDir(), "config.json")
	config := `{"inbounds":[{"protocol":"socks","tag":"internal-socks-in","listen":"127.0.0.1","port":20800,"settings":{"udp":true}}],"outbounds":[{"protocol":"freedom","tag":"direct"}]}`
	if err := os.WriteFile(path, []byte(config), 0600); err != nil {
		t.Fatal(err)
	}
	built, err := loadConfig(path)
	if err != nil {
		t.Fatalf("static validation must build without starting Xray: %v", err)
	}
	if built == nil || len(built.App) == 0 {
		t.Fatal("validated config did not include runtime applications")
	}
}

func TestValidationRejectsUnsupportedProtocol(t *testing.T) {
	path := filepath.Join(t.TempDir(), "config.json")
	if err := os.WriteFile(path, []byte(`{"outbounds":[{"protocol":"unavailable"}]}`), 0600); err != nil {
		t.Fatal(err)
	}
	if _, err := loadConfig(path); err == nil {
		t.Fatal("unsupported protocol accepted")
	}
}

func TestObservatorySubjectCountAndConfigBuild(t *testing.T) {
	path := filepath.Join(t.TempDir(), "config.json")
	config := `{
		"inbounds":[{"protocol":"socks","tag":"urltest-in-0","listen":"127.0.0.1","port":20800,"settings":{"udp":true}}],
		"outbounds":[{"protocol":"freedom","tag":"urltest-out-0"},{"protocol":"freedom","tag":"urltest-out-1"}],
		"observatory":{
			"subjectSelector":["urltest-out-0","urltest-out-1"],
			"probeURL":"https://example.com/generate_204",
			"probeInterval":"24h",
			"enableConcurrency":true
		},
		"routing":{"domainStrategy":"AsIs","rules":[{"type":"field","inboundTag":["urltest-in-0"],"outboundTag":"urltest-out-0"}]}
	}`
	if err := os.WriteFile(path, []byte(config), 0600); err != nil {
		t.Fatal(err)
	}
	if got := observatorySubjectCount(path); got != 2 {
		t.Fatalf("observatory subject count = %d, want 2", got)
	}
	if built, err := loadConfig(path); err != nil || built == nil {
		t.Fatalf("observatory config must build: %v", err)
	}
}

func TestObservatoryReportsProbeResults(t *testing.T) {
	probeServer := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))
	defer probeServer.Close()
	path := filepath.Join(t.TempDir(), "config.json")
	config := fmt.Sprintf(`{
		"outbounds":[{"protocol":"freedom","tag":"urltest-out-0"}],
		"observatory":{
			"subjectSelector":["urltest-out-0"],
			"probeURL":%q,
			"probeInterval":"24h",
			"enableConcurrency":true
		}
	}`, probeServer.URL+"/generate_204")
	if err := os.WriteFile(path, []byte(config), 0600); err != nil {
		t.Fatal(err)
	}
	built, err := loadConfig(path)
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	instance, err := core.NewWithContext(ctx, built)
	if err != nil {
		t.Fatal(err)
	}
	if err := instance.Start(); err != nil {
		t.Fatal(err)
	}
	defer instance.Close()

	events := make(chan map[string]any, 1)
	go watchObservatory(ctx, instance, 1, func(event any) {
		if value, ok := event.(map[string]any); ok {
			events <- value
		}
	})
	select {
	case event := <-events:
		if event["event"] != "urltest-results" {
			t.Fatalf("unexpected event: %v", event["event"])
		}
		raw, ok := event["status"].(json.RawMessage)
		if !ok {
			t.Fatalf("status type = %T", event["status"])
		}
		var statuses []observatory.OutboundStatus
		if err := json.Unmarshal(raw, &statuses); err != nil {
			t.Fatal(err)
		}
		if len(statuses) != 1 || statuses[0].OutboundTag != "urltest-out-0" ||
			!statuses[0].Alive || statuses[0].LastTryTime == 0 {
			t.Fatalf("unexpected observatory status: %+v", statuses)
		}
	case <-time.After(10 * time.Second):
		t.Fatal("observatory probe result timed out")
	}
}
