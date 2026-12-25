//go:build windows

package main

import (
	"errors"
	"github.com/xtls/xray-core/core"
)

func run(*core.Config, string, string, bool, int) error {
	return errors.New("Android runner cannot run on Windows")
}
