//go:build android || linux || darwin

// Package telemetry answers resource requests on the runner's private WATCH channel.
package telemetry

import (
	"bufio"
	"os"
	"strconv"
	"strings"

	"golang.org/x/sys/unix"
)

type resourceEvent struct {
	Event     string `json:"event"`
	Request   uint64 `json:"request"`
	CPUMillis *int64 `json:"cpuMs,omitempty"`
	PSSKiB    int64  `json:"pssKiB,omitempty"`
}

// Handle answers one request. Resource collection is idle without requests.
func Handle(fields []string, emit func(any)) {
	if len(fields) != 3 || fields[0] != "RUNTIME" {
		return
	}
	id, err := strconv.ParseUint(fields[1], 10, 64)
	if err != nil {
		return
	}
	metrics := fields[2]
	result := resourceEvent{Event: "runtime-stats", Request: id}
	if metrics == "CPU" || metrics == "BOTH" {
		var usage unix.Rusage
		if unix.Getrusage(unix.RUSAGE_SELF, &usage) == nil {
			ms := (usage.Utime.Nano() + usage.Stime.Nano()) / 1_000_000
			result.CPUMillis = &ms
		}
	}
	if metrics == "PSS" || metrics == "BOTH" {
		result.PSSKiB = readPSS("/proc/self/smaps_rollup")
		if result.PSSKiB == 0 {
			result.PSSKiB = readPSS("/proc/self/smaps")
		}
	}
	emit(result)
}

func readPSS(path string) int64 {
	file, err := os.Open(path)
	if err != nil {
		return 0
	}
	defer file.Close()
	var total int64
	scanner := bufio.NewScanner(file)
	for scanner.Scan() {
		value, found := strings.CutPrefix(scanner.Text(), "Pss:")
		if !found {
			continue
		}
		fields := strings.Fields(value)
		if len(fields) != 2 || fields[1] != "kB" {
			return 0
		}
		kb, err := strconv.ParseInt(fields[0], 10, 64)
		if err != nil || kb < 0 {
			return 0
		}
		total += kb
	}
	if scanner.Err() != nil {
		return 0
	}
	return total
}
