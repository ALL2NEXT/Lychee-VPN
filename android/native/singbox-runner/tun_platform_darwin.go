package main

import (
	"context"
	"errors"
)

func withTunPlatform(context.Context, int) (context.Context, error) {
	return nil, errors.New("Android TUN handoff requires a Linux TUN descriptor")
}
