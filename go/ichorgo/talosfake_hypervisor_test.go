package ichorgo

import (
	"context"

	machineapi "github.com/siderolabs/talos/pkg/machinery/api/machine"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// fakeVMCall is one HypervisorService power request the fake received.
type fakeVMCall struct {
	node, method, vm string
	force            bool
}

// fakeTalosHypervisor answers HypervisorService Start, Stop and Reboot (Talos 1.15): it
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
