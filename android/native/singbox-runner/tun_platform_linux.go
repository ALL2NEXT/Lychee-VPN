package main

import (
	"context"
	"net/netip"

	"github.com/sagernet/sing-box/adapter"
	"github.com/sagernet/sing-box/option"
	tun "github.com/sagernet/sing-tun"
	"github.com/sagernet/sing/service"
	"golang.org/x/sys/unix"
)

type fdTunPlatform struct {
	platformInterfaceStub
	fd        int
	addresses []netip.Addr
}

func withTunPlatform(ctx context.Context, fd int) (context.Context, error) {
	return service.ContextWith[adapter.PlatformInterface](ctx, &fdTunPlatform{fd: fd}), nil
}

func (*fdTunPlatform) UsePlatformInterface() bool { return true }

func (*fdTunPlatform) UsePlatformAutoDetectInterfaceControl() bool { return false }

func (*fdTunPlatform) UsePlatformDefaultInterfaceMonitor() bool { return false }

func (p *fdTunPlatform) OpenInterface(options *tun.Options, _ option.TunPlatformOptions) (tun.Tun, error) {
	ifr, err := unix.NewIfreq("")
	if err != nil {
		return nil, err
	}
	if err = unix.IoctlIfreq(p.fd, unix.TUNGETIFF, ifr); err != nil {
		return nil, err
	}
	fd, err := unix.FcntlInt(uintptr(p.fd), unix.F_DUPFD_CLOEXEC, 3)
	if err != nil {
		return nil, err
	}
	if err = unix.SetNonblock(fd, true); err != nil {
		_ = unix.Close(fd)
		return nil, err
	}
	options.Name = ifr.Name()
	options.FileDescriptor = fd
	device, err := tun.New(*options)
	if err != nil {
		_ = unix.Close(fd)
		return nil, err
	}
	if options.InterfaceMonitor != nil {
		options.InterfaceMonitor.RegisterMyInterface(options.Name)
	}
	for _, prefix := range options.Inet4Address {
		p.addresses = append(p.addresses, prefix.Addr())
	}
	for _, prefix := range options.Inet6Address {
		p.addresses = append(p.addresses, prefix.Addr())
	}
	return device, nil
}

func (p *fdTunPlatform) MyInterfaceAddress() []netip.Addr { return p.addresses }
