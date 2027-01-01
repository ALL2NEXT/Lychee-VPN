package main

import (
	"context"
	"os"
	"path/filepath"
	"runtime"
	"strings"
	"testing"

	box "github.com/sagernet/sing-box"
	C "github.com/sagernet/sing-box/constant"
)

// Exercise the exact URI-generated configurations with the pinned core, including
// startup: parsing alone does not catch invalid DNS dependencies and TLS options.
func TestKotlinConfigurationFixtures(t *testing.T) {
	files, err := filepath.Glob("../../app/build/singbox-config-fixtures/*.json")
	if err != nil {
		t.Fatal(err)
	}
	if len(files) == 0 {
		t.Skip("run :app:testDebugUnitTest to export Kotlin configuration fixtures")
	}
	// An "unknown" version only warns about removed configuration fields.
	version, err := os.ReadFile("../../app/build/remote-rule-set-fixtures/singbox-version.txt")
	if err != nil {
		t.Fatal(err)
	}
	originalVersion := C.Version
	C.Version = strings.TrimSpace(string(version))
	defer func() { C.Version = originalVersion }()
	// Use the runner's --check path without opening a TUN or downloading rules.
	checks := []string{
		"../../app/build/core-tun-config-fixtures/sing-tun.json",
		"../../app/build/remote-rule-set-fixtures/rule.json",
	}
	checks = append(checks, "../../app/build/inbound-routing-fixtures/direct.json")
	for _, local := range []string{"DIRECT", "RULE", "GLOBAL"} {
		for _, lan := range []string{"DIRECT", "RULE", "GLOBAL"} {
			checks = append(checks, "../../app/build/inbound-routing-fixtures/singbox-"+local+"-"+lan+".json")
		}
	}
	for _, path := range checks {
		t.Run(filepath.Base(path), func(t *testing.T) {
			if err := validate(path, t.TempDir()); err != nil {
				t.Fatal(err)
			}
		})
	}
	ruleSetDirectory, err := filepath.Abs("../../app/src/main/assets/rule-sets")
	if err != nil {
		t.Fatal(err)
	}
	for _, path := range files {
		// Naive 依赖 Android 构建中提供的运行库。
		if runtime.GOOS != "android" && filepath.Base(path) == "extra-naive-android.json" {
			continue
		}
		path, err := filepath.Abs(path)
		if err != nil {
			t.Fatal(err)
		}
		t.Run(filepath.Base(path), func(t *testing.T) {
			t.Chdir(t.TempDir())
			ctx := runnerContext(context.Background(), "")
			options, err := loadConfig(ctx, path)
			if err != nil {
				t.Fatal(err)
			}
			if options.Route != nil {
				for index := range options.Route.RuleSet {
					ruleSet := &options.Route.RuleSet[index]
					if ruleSet.Type != C.RuleSetTypeLocal || ruleSet.LocalOptions.Path == "" {
						continue
					}
					localPath := strings.ReplaceAll(ruleSet.LocalOptions.Path, "\\", "/")
					bundledPath := filepath.Join(ruleSetDirectory, filepath.Base(localPath))
					if _, err := os.Stat(bundledPath); err == nil {
						ruleSet.LocalOptions.Path = bundledPath
					}
				}
			}
			// Keep the controller enabled without relying on the app's fixed port.
			if experimental := options.Experimental; experimental != nil && experimental.ClashAPI != nil &&
				experimental.ClashAPI.ExternalController != "" {
				experimental.ClashAPI.ExternalController = "127.0.0.1:0"
			}
			instance, err := box.New(box.Options{Context: ctx, Options: options})
			if err != nil {
				t.Fatal(err)
			}
			defer instance.Close()
			if err := instance.Start(); err != nil {
				t.Fatal(err)
			}
		})
	}
}
