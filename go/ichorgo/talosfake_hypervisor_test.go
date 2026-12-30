package ichorgo

import (
	"context"
	"maps"
	"slices"

	machineapi "github.com/siderolabs/talos/pkg/machinery/api/machine"
	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// fakeVMCall is one HypervisorService power request the fake received.
type fakeVMCall struct {
	node, method, vm string
	force            bool
}

// fakeTalosHypervisor answers HypervisorService Start, Stop, Reboot and ConsoleStream (Talos 1.15): it
// records each request; hypervisorErr answers instead when set, and a node before v1.15
// answers Unimplemented, like a node without the service.
type fakeTalosHypervisor struct {
	machineapi.UnimplementedHypervisorServiceServer

	f *fakeTalos
}

func (h fakeTalosHypervisor) power(ctx context.Context, method, vm string, force bool) error {
	node, err := h.f.enter(ctx, "Hypervisor"+method)
	if err != nil {
		return err
	}

	h.f.mu.Lock()
	defer h.f.mu.Unlock()

	if compareVersions(h.f.versions[node], "v1.15.0-alpha.0") < 0 {
		return status.Error(codes.Unimplemented, "unknown service machine.HypervisorService")
	}

	if h.f.hypervisorErr != nil {
		return h.f.hypervisorErr
	}

	h.f.vmCalls = append(h.f.vmCalls, fakeVMCall{node: node, method: method, vm: vm, force: force})

	return nil
}

func (h fakeTalosHypervisor) Start(ctx context.Context, req *machineapi.VirtualMachineStartRequest) (*machineapi.VirtualMachineStartResponse, error) {
	if err := h.power(ctx, "Start", req.GetName(), false); err != nil {
		return nil, err
	}

	return &machineapi.VirtualMachineStartResponse{}, nil
}

func (h fakeTalosHypervisor) Stop(ctx context.Context, req *machineapi.VirtualMachineStopRequest) (*machineapi.VirtualMachineStopResponse, error) {
	if err := h.power(ctx, "Stop", req.GetName(), req.GetForce()); err != nil {
		return nil, err
	}

	return &machineapi.VirtualMachineStopResponse{}, nil
}

func (h fakeTalosHypervisor) Reboot(ctx context.Context, req *machineapi.VirtualMachineRebootRequest) (*machineapi.VirtualMachineRebootResponse, error) {
	if err := h.power(ctx, "Reboot", req.GetName(), req.GetForce()); err != nil {
		return nil, err
	}

	return &machineapi.VirtualMachineRebootResponse{}, nil
}

// vmCallsSeen are the power requests the fake received, in order.
func (f *fakeTalos) vmCallsSeen() []fakeVMCall {
	f.mu.Lock()
	defer f.mu.Unlock()

	return append([]fakeVMCall(nil), f.vmCalls...)
}

// fakeVMConsole is the fake's ConsoleStream state: the VMs attached now (one session per VM,
// like the node), every attach received, the size of every stdin frame, and err answering
// every attach instead when set.
type fakeVMConsole struct {
	busy     map[string]bool
	attaches []string
	frames   []int
	err      error
}

// ConsoleStream greets the attached VM with one line, then echoes every stdin frame back
// until the client detaches or types "exit\r" (the guest ends the session).
func (h fakeTalosHypervisor) ConsoleStream(stream grpc.BidiStreamingServer[machineapi.ConsoleRequest, machineapi.ConsoleResponse]) error {
	node, err := h.f.enter(stream.Context(), "HypervisorConsole")
	if err != nil {
		return err
	}

	first, err := stream.Recv()
	if err != nil {
		return err
	}

	vm := first.GetAttach().GetName()
	if err := h.f.attachConsole(node, vm); err != nil {
		return err
	}

	defer h.f.detachConsole(vm)

	if err := stream.Send(&machineapi.ConsoleResponse{StdoutData: []byte("console of " + vm + "\r\n")}); err != nil {
		return err
	}

	for {
		req, err := stream.Recv()
		if err != nil {
			return nil //nolint:nilerr // a detach (EOF or cancel) ends the session
		}

		data := req.GetStdinData()

		h.f.mu.Lock()
		h.f.console.frames = append(h.f.console.frames, len(data))
		h.f.mu.Unlock()

		if string(data) == "exit\r" {
			return nil
		}

		if err := stream.Send(&machineapi.ConsoleResponse{StdoutData: data}); err != nil {
			return err
		}
	}
}

func (f *fakeTalos) attachConsole(node, vm string) error {
	f.mu.Lock()
	defer f.mu.Unlock()

	switch {
	case compareVersions(f.versions[node], "v1.15.0-alpha.0") < 0:
		return status.Error(codes.Unimplemented, "unknown service machine.HypervisorService")
	case vm == "":
		return status.Error(codes.InvalidArgument, "first console frame must attach a named virtual machine")
	case f.console.err != nil:
		return f.console.err
	case f.console.busy[vm]:
		return status.Error(codes.AlreadyExists, "virtual machine console is already attached")
	}

	if f.console.busy == nil {
		f.console.busy = map[string]bool{}
	}

	f.console.busy[vm] = true
	f.console.attaches = append(f.console.attaches, vm)

	return nil
}

func (f *fakeTalos) detachConsole(vm string) {
	f.mu.Lock()
	defer f.mu.Unlock()

	delete(f.console.busy, vm)
}

// consoleSeen is a copy of the console state.
func (f *fakeTalos) consoleSeen() fakeVMConsole {
	f.mu.Lock()
	defer f.mu.Unlock()

	return fakeVMConsole{
		busy:     maps.Clone(f.console.busy),
		attaches: slices.Clone(f.console.attaches),
		frames:   slices.Clone(f.console.frames),
	}
}
