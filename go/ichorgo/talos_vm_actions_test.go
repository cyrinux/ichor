package ichorgo

import (
	"errors"
	"strings"
	"testing"

	"github.com/cosi-project/runtime/pkg/resource/meta"
	"github.com/siderolabs/talos/pkg/machinery/config/machine"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// vmPowerNode is a Talos 1.15 hypervisor node with three invented VMs: "web" running,
// "idle" stopped, and "fresh" with a spec and no status yet.
func vmPowerNode(t *testing.T, node, version string) (*fakeTalos, string) {
	t.Helper()

	f := newFakeTalos()
	f.addNode(t, node, version, machine.TypeWorker)
	f.put(node,
		resourceDefinition(t, meta.ResourceDefinitionSpec{Type: vmStatusType, DefaultNamespace: hypervisorNamespace}),
		untypedResource(t, vmStatusType, "web", vmStatusRunningYAML),
		untypedResource(t, vmStatusType, "idle", vmStatusNumericYAML),
		untypedResource(t, vmSpecType, "fresh", vmSpecFreshYAML),
	)

	return f, f.start(t, node)
}

func TestNodeVMAction(t *testing.T) {
	const node = "192.0.2.61"

	tests := []struct {
		name, vm, action string
		force            bool
		want             fakeVMCall
		untilNodeReboot  bool
	}{
		{name: "start a stopped VM", vm: "idle", action: "start", want: fakeVMCall{method: "Start", vm: "idle"}, untilNodeReboot: true},
		{name: "start a VM without a status", vm: "fresh", action: "start", want: fakeVMCall{method: "Start", vm: "fresh"}, untilNodeReboot: true},
		{name: "stop asks the guest", vm: "web", action: "stop", want: fakeVMCall{method: "Stop", vm: "web"}, untilNodeReboot: true},
		{name: "forced stop", vm: "web", action: "stop", force: true, want: fakeVMCall{method: "Stop", vm: "web", force: true}, untilNodeReboot: true},
		{name: "reboot asks the guest", vm: "web", action: "reboot", want: fakeVMCall{method: "Reboot", vm: "web"}},
		{name: "forced reboot", vm: "web", action: "reboot", force: true, want: fakeVMCall{method: "Reboot", vm: "web", force: true}},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			withDataDir(t)

			f, cfg := vmPowerNode(t, node, "v1.15.0")

			out, err := NodeVMAction(cfg, "fake", node, tt.vm, tt.action, tt.force)
			got := decodeJSON[talosVMActionResult](t, out, err)

			want := talosVMActionResult{Action: tt.action, Node: node, VM: tt.vm, Force: tt.force, UntilNodeReboot: tt.untilNodeReboot}
			if got != want {
				t.Errorf("result = %+v, want %+v", got, want)
			}

			tt.want.node = nodeKey(node)
			if calls := f.vmCallsSeen(); len(calls) != 1 || calls[0] != tt.want {
				t.Errorf("calls = %+v, want %+v", calls, tt.want)
			}

			entries := readAudit(t, "fake", "vm-"+tt.action)
			if len(entries) != 1 || entries[0].Node != node || entries[0].Object != tt.vm || entries[0].Outcome != auditOK ||
				!strings.Contains(entries[0].Params, "force="+map[bool]string{true: "true", false: "false"}[tt.force]) {
				t.Errorf("audit = %+v", entries)
			}
		})
	}
}

func TestNodeVMActionRefusals(t *testing.T) {
	const node = "192.0.2.62"

	tests := []struct {
		name, vm, action string
		force            bool
		version          string
		want             string
	}{
		{name: "start a running VM", vm: "web", action: "start", want: `virtual machine "web" is already running`},
		{name: "stop a stopped VM", vm: "idle", action: "stop", want: `virtual machine "idle" is already stopped`},
		{name: "forced stop of a stopped VM", vm: "idle", action: "stop", force: true, want: `virtual machine "idle" is already stopped`},
		{name: "reboot a stopped VM", vm: "idle", action: "reboot", want: `virtual machine "idle" is not running`},
		{name: "unknown VM", vm: "ghost", action: "stop", want: `no virtual machine "ghost" on this node`},
		{name: "unknown action", vm: "web", action: "pause", want: `unknown virtual machine action "pause"`},
		{name: "forced start", vm: "idle", action: "start", force: true, want: "only stop and reboot can be forced"},
		{name: "no VM named", vm: " ", action: "start", want: "no virtual machine given"},
		{name: "Talos 1.14", vm: "web", action: "stop", version: "v1.14.7", want: "needs Talos v1.15 or newer"},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			withDataDir(t)

			var (
				f   *fakeTalos
				cfg string
			)

			if tt.version == "" {
				f, cfg = vmPowerNode(t, node, "v1.15.0")
			} else {
				// An older node registers no hypervisor type.
				f = newFakeTalos()
				f.addNode(t, node, tt.version, machine.TypeWorker)
				cfg = f.start(t, node)
			}

			_, err := NodeVMAction(cfg, "fake", node, tt.vm, tt.action, tt.force)
			if err == nil || !strings.Contains(err.Error(), tt.want) {
				t.Fatalf("err = %v, want %q", err, tt.want)
			}

			if calls := f.vmCallsSeen(); len(calls) != 0 {
				t.Errorf("a refused action reached the node: %+v", calls)
			}
		})
	}
}

// A role below os:operator is refused by the node: the error names the role it needs.
func TestNodeVMActionPermissionDenied(t *testing.T) {
	withDataDir(t)

	const node = "192.0.2.63"

	f, cfg := vmPowerNode(t, node, "v1.15.0")
	f.hypervisorErr = status.Error(codes.PermissionDenied, "not authorized")

	_, err := NodeVMAction(cfg, "fake", node, "web", "stop", false)
	if err == nil || !strings.Contains(err.Error(), "needs the os:operator role") {
		t.Fatalf("err = %v", err)
	}

	if e := readAudit(t, "fake", "vm-stop"); len(e) != 1 || e[0].Outcome == auditOK {
		t.Errorf("audit = %+v", e)
	}
}

func TestNodeVMActionDemo(t *testing.T) {
	withDataDir(t)

	yaml := demoConfigForTest(t)

	var host nodeOverview

	for _, n := range demoNodes() {
		if n.Hostname == demoVMHost {
			host = n
		}
	}

	for _, action := range []string{"start", "stop", "reboot"} {
		if _, err := NodeVMAction(yaml, "", host.Node, "build-runner", action, false); !errors.Is(err, errDemoUnavailable) &&
			(err == nil || err.Error() != errDemoUnavailable.Error()) {
			t.Errorf("%s on the demo: %v", action, err)
		}
	}
}

func TestTalosVMRefusal(t *testing.T) {
	tests := []struct {
		action, power string
		refused       bool
	}{
		{"start", "running", true},
		{"start", "stopped", false},
		{"start", "unknown", false},
		{"start", "", false},
		{"stop", "running", false},
		{"stop", "stopped", true},
		{"stop", "unknown", false},
		{"reboot", "running", false},
		{"reboot", "stopped", true},
		{"reboot", "", false},
	}

	for _, tt := range tests {
		if err := talosVMRefusal(tt.action, "vm", tt.power); (err != nil) != tt.refused {
			t.Errorf("talosVMRefusal(%s, %q) = %v, refused %t", tt.action, tt.power, err, tt.refused)
		}
	}
}
