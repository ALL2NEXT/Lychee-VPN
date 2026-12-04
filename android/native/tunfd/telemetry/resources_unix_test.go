//go:build android || linux || darwin

package telemetry

import (
	"os"
	"path/filepath"
	"testing"
)

func TestPSSReadsOnlyProportionalResidentMemory(t *testing.T) {
	path := filepath.Join(t.TempDir(), "smaps")
	contents := "Rss: 100 kB\nPss: 20 kB\nPss_Anon: 14 kB\nSwapPss: 30 kB\nPss: 50 kB\n"
	if err := os.WriteFile(path, []byte(contents), 0600); err != nil {
		t.Fatal(err)
	}
	if pss := readPSS(path); pss != 70 {
		t.Fatalf("PSS = %d, want 70 KiB", pss)
	}
	if pss := readPSS(path + ".missing"); pss != 0 {
		t.Fatalf("missing PSS = %d, want unavailable", pss)
	}
}

func TestCPURequestReturnsItsIDAndProcessCPUTime(t *testing.T) {
	called := false
	Handle([]string{"RUNTIME", "42", "CPU"}, func(event any) {
		called = true
		result := event.(resourceEvent)
		if result.Request != 42 || result.CPUMillis == nil || *result.CPUMillis < 0 || result.PSSKiB != 0 {
			t.Fatalf("unexpected resource response %+v", result)
		}
	})
	if !called {
		t.Fatal("CPU request was not answered")
	}
}
