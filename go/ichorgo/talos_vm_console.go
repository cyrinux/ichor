package ichorgo

import (
	"context"
	"errors"
	"fmt"
	"io"
	"strings"
	"sync"

	machineapi "github.com/siderolabs/talos/pkg/machinery/api/machine"
	"github.com/siderolabs/talos/pkg/machinery/client"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// The serial console of a Talos virtual machine (Talos 1.15), like
// `talosctl hypervisor console <vm>`: HypervisorService.ConsoleStream (os:admin). The first
// request attaches the VM by name, the next ones carry typed bytes (at most 64 KiB a frame),
// the answers carry the guest's output. One session per VM at a time; only live output is
// sent (no replay) and a serial console has no size. Ctrl-] is not special on the phone: the
// app's Close button detaches.

// talosVMConsoleRole is the role the console and the VM's persisted log need.
const talosVMConsoleRole = "os:admin"

// talosVMConsoleFrame is the most stdin bytes the node takes in one request.
const talosVMConsoleFrame = 64 << 10

// talosVMConsoleEnded is how a console ends from the node's side: the guest powered off or
// closed its serial port, or the node dropped the session.
const talosVMConsoleEnded = "disconnected: the virtual machine stopped or the node ended the session"

// StartNodeVMConsole opens the serial console of the Talos virtual machine vm on node, like
// `talosctl hypervisor console VM` (os:admin), in the app's terminal (the same DebugSession
// as the KubeVirt console). Typed bytes go to the guest as they are and Resize does nothing.
// Refused before attaching when the VM is unknown or stopped, or the node is older than
// Talos 1.15; a second attach says the console is in use. The session ends with code 0 when
// the node ends it. The demo cluster refuses it. Recorded in the audit log as vm-console.
func StartNodeVMConsole(configYAML, contextName, node, vm string, listener DebugListener) *DebugSession {
	// Only the target is unmasked: the terminal stream is not masked (see StartDebugShell).
	contextName, node = unmaskTarget(configYAML, contextName, node)
	vm = privacy.unmaskText(strings.TrimSpace(vm))

	d, ctx := newDebugSession(listener)

	go d.runNodeVMConsole(ctx, configYAML, contextName, node, vm)

	return d
}

func (d *DebugSession) runNodeVMConsole(ctx context.Context, configYAML, contextName, node, vm string) {
	defer d.cancel()
	defer onPanic(func(msg string) { d.exit(-1, msg) })

	if vm == "" {
		d.exit(-1, "no virtual machine given")

		return
	}

	// The audit entry is written once the node answered the attach (or refused it).
	var once sync.Once

	audit := func(err error) {
		once.Do(func() {
			recordOutcome(configYAML, contextName, auditAction{Action: "vm-console", Node: node, Object: vm}, err)
		})
	}

	if isDemoContext(configYAML, contextName) {
		audit(errDemoUnavailable)
		d.exit(-1, errDemoUnavailable.Error())

		return
	}

	s, release, err := acquireNode(configYAML, contextName, node)
	if err != nil {
		audit(err)
		d.exit(-1, err.Error())

		return
	}

	defer release()

	nodeCtx := client.WithNode(ctx, node)

	stream, err := openTalosVMConsole(nodeCtx, s, node, vm)
	if err != nil {
		audit(err)
		d.exit(-1, err.Error())

		return
	}

	d.listener.OnStatus("Attached to the serial console of " + vm + ": output shows as the guest writes it")

	go d.forwardTalosConsoleInput(ctx, stream)

	d.receiveTalosConsole(ctx, stream, vm, audit)
}

// talosVMConsoleStream is the client side of HypervisorService.ConsoleStream.
type talosVMConsoleStream interface {
	Send(*machineapi.ConsoleRequest) error
	Recv() (*machineapi.ConsoleResponse, error)
	CloseSend() error
}

// openTalosVMConsole checks the node has the hypervisor and vm is not stopped, then attaches
// its console. Refusals come back as plain sentences.
func openTalosVMConsole(ctx context.Context, s *session, node, vm string) (talosVMConsoleStream, error) {
	known, err := s.hasResourceType(ctx, node, vmStatusType)
	if err != nil {
		return nil, s.friendlyErr(node, err)
	}

	if !known {
		return nil, errors.New(unsupportedNodeVMs(s.nodeVersion(ctx, node)).Reason)
	}

	power, err := talosVMPowerState(ctx, s.client, vm)
	if err != nil {
		return nil, s.friendlyErr(node, err)
	}

	if power == vmPowerStopped {
		return nil, errTalosVMNotRunning(vm)
	}

	stream, err := s.client.HypervisorService().ConsoleStream(ctx)
	if err != nil {
		return nil, s.friendlyErr(node, talosVMConsoleErr(vm, err))
	}

	err = stream.Send(&machineapi.ConsoleRequest{Request: &machineapi.ConsoleRequest_Attach{
		Attach: &machineapi.ConsoleAttach{Name: vm},
	}})
	if err != nil {
		return nil, s.friendlyErr(node, talosVMConsoleErr(vm, err))
	}

	return stream, nil
}

func errTalosVMNotRunning(vm string) error {
	return fmt.Errorf("virtual machine %q is not running: start it first", vm)
}

// talosVMConsoleErr turns the node's refusals of a console or a VM log into plain
// sentences; other errors are left as they are.
func talosVMConsoleErr(vm string, err error) error {
	switch status.Code(err) { //nolint:exhaustive
	case codes.AlreadyExists:
		return fmt.Errorf("the console of %q is in use: another session is attached (one at a time)", vm)
	case codes.FailedPrecondition:
		return errTalosVMNotRunning(vm)
	case codes.NotFound:
		return errTalosVMUnknown(vm)
	case codes.PermissionDenied:
		return fmt.Errorf("needs the %s role: %s", talosVMConsoleRole, status.Convert(err).Message())
	}

	return err
}

// forwardTalosConsoleInput sends typed bytes to the guest, split into frames the node takes.
// Resizes are dropped: a serial console has no size.
func (d *DebugSession) forwardTalosConsoleInput(ctx context.Context, stream talosVMConsoleStream) {
	for {
		select {
		case <-ctx.Done():
			return
		case in := <-d.send:
			for data := in.data; len(data) > 0; {
				n := min(len(data), talosVMConsoleFrame)
				if err := stream.Send(&machineapi.ConsoleRequest{Request: &machineapi.ConsoleRequest_StdinData{StdinData: data[:n]}}); err != nil {
					return
				}

				data = data[n:]
			}
		}
	}
}

// receiveTalosConsole hands the guest's output to the terminal until the session ends. The
// first answer (output or refusal) settles the audit entry.
func (d *DebugSession) receiveTalosConsole(ctx context.Context, stream talosVMConsoleStream, vm string, audit func(error)) {
	for {
		msg, err := stream.Recv()

		switch {
		case ctx.Err() != nil:
			audit(nil)
			d.exit(-1, "closed")

			return
		case errors.Is(err, io.EOF):
			audit(nil)
			d.exit(0, talosVMConsoleEnded)

			return
		case err != nil:
			err = talosVMConsoleErr(vm, err)
			audit(err)
			d.exit(-1, friendlyError(err))

			return
		}

		audit(nil)

		if out := msg.GetStdoutData(); len(out) > 0 {
			d.listener.OnOutput(out)
		}
	}
}
