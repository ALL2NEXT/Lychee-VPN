package main

import (
	"context"
	"net"
	"sync/atomic"
	"time"

	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/log"
	"github.com/sagernet/sing/common/bufio"
	N "github.com/sagernet/sing/common/network"
)

const (
	lanInboundTag     = "lan-socks-in"
	coreTunInboundTag = "core-tun-in"
)

type sessionTrafficCounters struct {
	lan inboundTrafficCounters
	tun inboundTrafficCounters
}

type inboundTrafficCounters struct {
	upload   atomic.Int64
	download atomic.Int64
}

func (c *inboundTrafficCounters) snapshot() (int64, int64) {
	return c.upload.Load(), c.download.Load()
}

// Count LAN and TUN ingress before sniffing or DNS hijacking.
type trafficInboundRegistry struct {
	adapter.InboundRegistry
	traffic *sessionTrafficCounters
}

func (r *trafficInboundRegistry) Create(ctx context.Context, router adapter.Router, logger log.ContextLogger, tag, inboundType string, options any) (adapter.Inbound, error) {
	switch tag {
	case lanInboundTag:
		router = &trafficRouter{Router: router, traffic: &r.traffic.lan}
	case coreTunInboundTag:
		router = &trafficRouter{Router: router, traffic: &r.traffic.tun}
	}
	return r.InboundRegistry.Create(ctx, router, logger, tag, inboundType, options)
}

type trafficRouter struct {
	adapter.Router
	traffic *inboundTrafficCounters
}

func (r *trafficRouter) countConnection(conn net.Conn) net.Conn {
	return bufio.NewInt64CounterConn(conn, []*atomic.Int64{&r.traffic.upload}, []*atomic.Int64{&r.traffic.download})
}

func (r *trafficRouter) countPacketConnection(conn N.PacketConn) N.PacketConn {
	return bufio.NewInt64CounterPacketConn(conn, []*atomic.Int64{&r.traffic.upload}, nil, []*atomic.Int64{&r.traffic.download}, nil)
}

func (r *trafficRouter) RouteConnection(ctx context.Context, conn net.Conn, metadata adapter.InboundContext) error {
	return r.Router.RouteConnection(ctx, r.countConnection(conn), metadata)
}

func (r *trafficRouter) RoutePacketConnection(ctx context.Context, conn N.PacketConn, metadata adapter.InboundContext) error {
	return r.Router.RoutePacketConnection(ctx, r.countPacketConnection(conn), metadata)
}

func (r *trafficRouter) RouteConnectionEx(ctx context.Context, conn net.Conn, metadata adapter.InboundContext, onClose N.CloseHandlerFunc) {
	r.Router.RouteConnectionEx(ctx, r.countConnection(conn), metadata, onClose)
}

func (r *trafficRouter) RoutePacketConnectionEx(ctx context.Context, conn N.PacketConn, metadata adapter.InboundContext, onClose N.CloseHandlerFunc) {
	r.Router.RoutePacketConnectionEx(ctx, r.countPacketConnection(conn), metadata, onClose)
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
		// The caller closes the core first, then flushes the final totals.
		report()
	}
}
