package ichorgo

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"time"

	"github.com/siderolabs/talos/pkg/machinery/api/common"
	machineapi "github.com/siderolabs/talos/pkg/machinery/api/machine"
	"github.com/siderolabs/talos/pkg/machinery/constants"
)

// The serial output of a Talos virtual machine kept on its host (Talos 1.15), like
// `talosctl logs --kind=vm VM [--tail N] [-f]`: the machine Logs RPC with
// LogsRequest.Kind = LOG_KIND_VM in the system namespace (os:admin). Unlike the console it
// survives the guest and is read by anyone with the role, so a guest that does not boot is
// debugged here.

// NodeVMLogs returns the last tailLines lines of vm's serial log on node as JSON logTail
// (same shape as ContainerLogs), like `talosctl logs --kind=vm VM --tail N` (os:admin).
// A node older than Talos 1.15 says so; the demo cluster shows a canned boot log.
func NodeVMLogs(configYAML, contextName, node, vm string, tailLines int) (out string, err error) {
	defer maskResult(&out, &err)

	contextName, node = unmaskTarget(configYAML, contextName, node)
	vm = privacy.unmaskText(strings.TrimSpace(vm))

	if isDemoContext(configYAML, contextName) {
		return demoRead("NodeVMLogs", configYAML, contextName, node, vm, fmt.Sprint(tailLines))
	}

	return withNodeSession(configYAML, contextName, node, callTimeout, func(ctx context.Context, s *session) (string, error) {
		n := clampTail(tailLines)

		recv, err := openTalosVMLog(ctx, s, node, vm, false, n)
		if err != nil {
			return "", err
		}

		return logTailJSON(recv, n)
	})
}

// StartNodeVMLogFollow streams vm's serial log from node, like
// `talosctl logs --kind=vm -f VM --tail N` (os:admin). See NodeVMLogs.
func StartNodeVMLogFollow(configYAML, contextName, node, vm string, tailLines int, listener LogListener) *LogRun {
	contextName, node = unmaskTarget(configYAML, contextName, node)
	vm = privacy.unmaskText(strings.TrimSpace(vm))

	listener = maskedLogListener{listener}

	ctx, cancel := context.WithCancel(context.Background())
	tail := clampTail(tailLines)

	open := func(ctx context.Context, s *session) (func() (*common.Data, error), error) {
		return openTalosVMLog(ctx, s, node, vm, true, tail)
	}

	go func() {
		defer cancel()
		defer onPanic(listener.OnDone)

		if isDemoContext(configYAML, contextName) {
			listener.OnDone(followDemoVMLog(ctx, configYAML, contextName, node, vm, tail, listener))

			return
		}

		listener.OnDone(followLog(ctx, configYAML, contextName, node, open, listener, vm, tailLines))
	}()

	return &LogRun{cancel: cancel}
}

// openTalosVMLog checks the node has the hypervisor, then opens vm's serial log (ctx targets
// the node). The node's refusals (the role, an unknown VM) arrive with the first read: they
// come back as plain sentences.
func openTalosVMLog(ctx context.Context, s *session, node, vm string, follow bool, tail int) (func() (*common.Data, error), error) {
	if vm == "" {
		return nil, errors.New("no virtual machine given")
	}

	known, err := s.hasResourceType(ctx, node, vmStatusType)
	if err != nil {
		return nil, s.friendlyErr(node, err)
	}

	if !known {
		return nil, errors.New(unsupportedNodeVMs(s.nodeVersion(ctx, node)).Reason)
	}

	stream, err := s.client.LogsWithKind(ctx, constants.SystemContainerdNamespace, common.ContainerDriver_CONTAINERD,
		vm, follow, int32(tail), machineapi.LogKind_LOG_KIND_VM)
	if err != nil {
		return nil, s.friendlyErr(node, talosVMConsoleErr(vm, err))
	}

	return func() (*common.Data, error) {
		msg, err := stream.Recv()
		if err != nil {
			return nil, talosVMConsoleErr(vm, err)
		}

		return msg, nil
	}, nil
}

// followDemoVMLog plays the demo VM's canned boot log, then a heartbeat line every few
// seconds until cancelled.
func followDemoVMLog(ctx context.Context, configYAML, contextName, node, vm string, tail int, listener LogListener) string {
	out, err := demoRead("NodeVMLogs", configYAML, contextName, node, vm, fmt.Sprint(tail))
	if err != nil {
		return err.Error()
	}

	var lines logTail
	if err := json.Unmarshal([]byte(out), &lines); err != nil {
		return err.Error()
	}

	for _, line := range lines.Lines {
		listener.OnLine(line)
	}

	ticker := time.NewTicker(3 * time.Second)
	defer ticker.Stop()

	for {
		select {
		case <-ctx.Done():
			return ""
		case at := <-ticker.C:
			listener.OnLine(at.UTC().Format(time.RFC3339) + " " + vm + " login: ")
		}
	}
}
