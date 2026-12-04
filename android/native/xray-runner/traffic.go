package main

import (
	"time"

	"github.com/xtls/xray-core/core"
	"github.com/xtls/xray-core/features/stats"
)

const (
	lanInboundTag     = "lan-socks-in"
	coreTunInboundTag = "core-tun-in"
)

func inboundTrafficReader(server *core.Instance, tag string) func() (int64, int64) {
	manager := server.GetFeature(stats.ManagerType()).(stats.Manager)
	// Keep direct references for the final snapshot after core shutdown.
	upload := manager.GetCounter("inbound>>>" + tag + ">>>traffic>>>uplink")
	download := manager.GetCounter("inbound>>>" + tag + ">>>traffic>>>downlink")
	return func() (int64, int64) {
		var up, down int64
		if upload != nil {
			up = upload.Value()
		}
		if download != nil {
			down = download.Value()
		}
		return up, down
	}
}

func startInboundTrafficReporter(event string, read func() (int64, int64)) func() {
	started := time.Now()
	report := func() {
		upload, download := read()
		emit(map[string]any{"event": event, "upload": upload, "download": download, "sampleMs": time.Since(started).Milliseconds()})
	}
	stop, done := make(chan struct{}), make(chan struct{})
	go func() {
		defer close(done)
		ticker := time.NewTicker(time.Second)
		defer ticker.Stop()
		for {
			select {
			case <-ticker.C:
				report()
			case <-stop:
				return
			}
		}
	}()
	return func() {
		close(stop)
		<-done
		report()
	}
}
