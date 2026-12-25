//go:build android || linux || darwin

package main

import (
	"context"
	"fmt"
	"io"
	"net"
	"os"
	"os/signal"
	"strconv"
	"syscall"
	"time"

	"github.com/xtls/xray-core/common/platform"
	"github.com/xtls/xray-core/core"
	"golang.org/x/sys/unix"
	"xyz.a202132/mobile/tunfd"
)

func controlConnection(path, token string) (*net.UnixConn, error) {
	conn, err := net.DialUnix("unix", nil, &net.UnixAddr{Name: path, Net: "unix"})
	if err != nil {
		return nil, err
	}
	_ = conn.SetDeadline(time.Now().Add(5 * time.Second))
	if _, err = fmt.Fprintf(conn, "WATCH %s\n", token); err != nil {
		conn.Close()
		return nil, err
	}
	return conn, nil
}

func run(config *core.Config, path, token string, useTun bool, observatorySubjectCount int) error {
	if path == "" || len(token) < 16 {
		return fmt.Errorf("missing control session")
	}
	watcher, err := controlConnection(path, token)
	if err != nil {
		return err
	}
	defer watcher.Close()
	_ = watcher.SetDeadline(time.Time{})
	ctx, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer cancel()
	if useTun {
		fd, err := tunfd.Receive(path, token)
		if err != nil {
			return fmt.Errorf("receive Android TUN: %w", err)
		}
		defer unix.Close(fd)
		if err := os.Setenv(platform.TunFdKey, strconv.Itoa(fd)); err != nil {
			return err
		}
	}
	// Bound teardown even on Android 7, where Process.destroyForcibly is
	// unavailable to the host.
	go func() { <-ctx.Done(); time.Sleep(2 * time.Second); os.Exit(0) }()
	server, err := core.NewWithContext(ctx, config)
	if err != nil {
		return err
	}
	if err := server.Start(); err != nil {
		server.Close()
		return err
	}
	go func() {
		_, _ = io.Copy(io.Discard, watcher)
		cancel()
	}()
	go watchObservatory(ctx, server, observatorySubjectCount, emit)
	emit(map[string]any{"event": "ready"})
	stopReporting := startInboundTrafficReporter("lan-traffic", inboundTrafficReader(server, lanInboundTag))
	defer stopReporting()
	if useTun {
		stopTunReporting := startInboundTrafficReporter("tun-traffic", inboundTrafficReader(server, coreTunInboundTag))
		defer stopTunReporting()
	}
	<-ctx.Done()
	return server.Close()
}
