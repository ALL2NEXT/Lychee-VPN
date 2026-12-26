//go:build android || linux || darwin

package main

import (
	"context"
	"fmt"
	"io"
	"net"
	"os"
	"os/signal"
	"syscall"

	"github.com/sagernet/sing/service"
	"golang.org/x/sys/unix"
	"xyz.a202132/mobile/tunfd"
)

func controlConnection(path string, token string) (*net.UnixConn, error) {
	conn, err := net.DialUnix("unix", nil, &net.UnixAddr{Name: path, Net: "unix"})
	if err != nil {
		return nil, err
	}
	if _, err = fmt.Fprintf(conn, "WATCH %s\n", token); err != nil {
		conn.Close()
		return nil, err
	}
	return conn, nil
}

func run(configPath string, controlPath string, token string, directory string, useTun bool) error {
	if controlPath == "" || len(token) < 16 {
		return fmt.Errorf("missing control session")
	}

	watcher, err := controlConnection(controlPath, token)
	if err != nil {
		return err
	}
	defer watcher.Close()

	ctx, cancel := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer cancel()
	go func() {
		_, _ = io.Copy(io.Discard, watcher)
		cancel()
	}()

	if useTun {
		fd, err := tunfd.Receive(controlPath, token)
		if err != nil {
			return fmt.Errorf("receive Android TUN: %w", err)
		}
		defer unix.Close(fd)
		ctx, err = withTunPlatform(ctx, fd)
		if err != nil {
			return err
		}
	}

	traffic := new(sessionTrafficCounters)
	ctx = service.ContextWith(ctx, traffic)
	instance, err := create(ctx, configPath, directory)
	if err != nil {
		return err
	}
	instance.Router().AppendTracker(&traffic.official)
	if err = instance.Start(); err != nil {
		instance.Close()
		return err
	}
	emit(map[string]any{"event": "ready"})
	stopReporting := startInboundTrafficReporter("lan-traffic", traffic.lan.snapshot)
	defer stopReporting()
	stopOfficial := startInboundTrafficReporter("official-traffic", traffic.official.snapshot)
	defer stopOfficial()
	if useTun {
		stopTunReporting := startInboundTrafficReporter("tun-traffic", traffic.tun.snapshot)
		defer stopTunReporting()
	}

	<-ctx.Done()
	return instance.Close()
}
