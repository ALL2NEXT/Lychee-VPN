package main

import (
	"context"
	"encoding/json"
	"time"

	"github.com/xtls/xray-core/app/observatory"
	"github.com/xtls/xray-core/core"
	"github.com/xtls/xray-core/features/extension"
)

// watchObservatory emits completed Xray Observatory probe statuses until every selected outbound has reported.
func watchObservatory(ctx context.Context, server *core.Instance, subjectCount int, emitEvent func(any)) {
	if subjectCount <= 0 {
		return
	}
	observer, ok := server.GetFeature(extension.ObservatoryType()).(extension.Observatory)
	if !ok {
		return
	}
	ticker := time.NewTicker(50 * time.Millisecond)
	defer ticker.Stop()
	emitted := 0
	for {
		select {
		case <-ctx.Done():
			return
		case <-ticker.C:
			message, err := observer.GetObservation(ctx)
			if err != nil {
				continue
			}
			result, ok := message.(*observatory.ObservationResult)
			if !ok {
				continue
			}
			completed := make([]*observatory.OutboundStatus, 0, len(result.Status))
			seen := make(map[string]struct{}, len(result.Status))
			for _, status := range result.Status {
				if status == nil || status.LastTryTime == 0 {
					continue
				}
				if _, duplicate := seen[status.OutboundTag]; duplicate {
					continue
				}
				seen[status.OutboundTag] = struct{}{}
				completed = append(completed, status)
			}
			if len(completed) > emitted {
				emitted = len(completed)
				encoded, err := json.Marshal(completed)
				if err == nil {
					emitEvent(map[string]any{"event": "urltest-results", "status": json.RawMessage(encoded)})
				}
			}
			if emitted >= subjectCount {
				return
			}
		}
	}
}
