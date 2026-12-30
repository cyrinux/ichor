package ichorgo

import (
	"github.com/siderolabs/talos/pkg/machinery/api/common"
	machineapi "github.com/siderolabs/talos/pkg/machinery/api/machine"
	"google.golang.org/grpc"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// fakeVMScreen is what the fake's Screenshot answers: chunks are sent in order, then errAfter
// (when set) ends the stream with an error; err answers instead of any chunk. requests are
// the requests received, in order.
type fakeVMScreen struct {
	chunks   [][]byte
	errAfter error
	err      error
	requests []fakeVMScreenRequest
}

type fakeVMScreenRequest struct {
	node, vm            string
	maxWidth, maxHeight uint32
}

func (h fakeTalosHypervisor) Screenshot(req *machineapi.VirtualMachineScreenshotRequest, stream grpc.ServerStreamingServer[common.Data]) error {
	node, err := h.f.enter(stream.Context(), "HypervisorScreenshot")
	if err != nil {
		return err
	}

	h.f.mu.Lock()
	version := h.f.versions[node]
	screen := h.f.screen
	h.f.screen.requests = append(h.f.screen.requests, fakeVMScreenRequest{
		node: node, vm: req.GetName(), maxWidth: req.GetMaxWidth(), maxHeight: req.GetMaxHeight(),
	})
	h.f.mu.Unlock()

	switch {
	case compareVersions(version, "v1.15.0-alpha.0") < 0:
		return status.Error(codes.Unimplemented, "unknown service machine.HypervisorService")
	case screen.err != nil:
		return screen.err
	}

	for _, chunk := range screen.chunks {
		if err := stream.Send(&common.Data{Bytes: chunk}); err != nil {
			return err
		}
	}

	return screen.errAfter
}

// screenRequestsSeen are the Screenshot requests the fake received, in order.
func (f *fakeTalos) screenRequestsSeen() []fakeVMScreenRequest {
	f.mu.Lock()
	defer f.mu.Unlock()

	return append([]fakeVMScreenRequest(nil), f.screen.requests...)
}
