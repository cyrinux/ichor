package ichorgo

import (
	"context"
	"errors"
	"fmt"
	"strings"

	"github.com/cosi-project/runtime/pkg/resource"
	"github.com/cosi-project/runtime/pkg/state"
	machineapi "github.com/siderolabs/talos/pkg/machinery/api/machine"
	"github.com/siderolabs/talos/pkg/machinery/client"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// The power actions of a Talos virtual machine (Talos 1.15), like `talosctl hypervisor
// start|stop|reboot <vm>`: HypervisorService Start, Stop and Reboot (os:operator or os:admin).
// Start and stop override the VM's configured powerState until the node reboots; reboot
// restarts a running guest. Stop and reboot ask the guest first; force destroys the domain
// instead (talosctl's --graceful=false). A call returns once the node accepted it: the apps
// read NodeVirtualMachines again to watch the VM move. Never retried: a retried reboot
// reboots twice.
const (
	talosVMStart  = "start"
	talosVMStop   = "stop"
	talosVMReboot = "reboot"
)

// talosVMPowerRole is the least role the hypervisor's power calls accept.
const talosVMPowerRole = "os:operator"

// talosVMActionResult is what NodeVMAction answers. UntilNodeReboot tells the apps that the
// action overrides the VM's configured powerState only until the node reboots (start, stop).
type talosVMActionResult struct {
	Action          string `json:"action"`
	Node            string `json:"node"`
	VM              string `json:"vm"`
	Force           bool   `json:"force"`
	UntilNodeReboot bool   `json:"untilNodeReboot"`
}

// NodeVMAction runs action (start, stop or reboot) on the Talos virtual machine vm of node,
// like `talosctl hypervisor start|stop|reboot` (os:operator). force (stop and reboot only)
// destroys the domain instead of asking the guest. The VM's status is read first: an unknown
// VM, a start of a running one, a stop or reboot of a stopped one are refused before the
// call. Returns {"action","node","vm","force","untilNodeReboot"} (see talosVMActionResult).
// The demo cluster refuses it; the audit log records it as vm-<action>.
func NodeVMAction(configYAML, contextName, node, vm, action string, force bool) (out string, err error) {
	defer maskResult(&out, &err)

	contextName, node = unmaskTarget(configYAML, contextName, node)
	vm, action = privacy.unmaskText(strings.TrimSpace(vm)), strings.TrimSpace(action)

	// An unknown verb is not an action on the cluster: refused before the audit log.
	if err := validateTalosVMVerb(action); err != nil {
		return "", err
	}

	defer recordAction(&err, configYAML, contextName, auditAction{Action: "vm-" + action, Node: node, Object: vm, Params: fmt.Sprintf("force=%t", force)})

	if err := validateTalosVMAction(vm, action, force); err != nil {
		return "", err
	}

	_, err = withNodeSessionFrom(context.Background(), configYAML, contextName, node, callTimeout, func(ctx context.Context, s *session) (struct{}, error) {
		if err := runTalosVMAction(ctx, s, node, vm, action, force); err != nil {
			return struct{}{}, err
		}

		out, err = toJSON(talosVMActionResult{
			Action: action, Node: node, VM: vm, Force: force, UntilNodeReboot: action != talosVMReboot,
		})

		return struct{}{}, err
	})

	return out, err
}

// runTalosVMAction reads vm's state on node (ctx targets it), refuses what it would not
// move, then makes the call. Errors come back friendly, a refused role named.
func runTalosVMAction(ctx context.Context, s *session, node, vm, action string, force bool) error {
	known, err := s.hasResourceType(ctx, node, vmStatusType)
	if err != nil {
		return s.friendlyErr(node, err)
	}

	if !known {
		return errors.New(unsupportedNodeVMs(s.nodeVersion(ctx, node)).Reason)
	}

	power, err := talosVMPowerState(ctx, s.client, vm)
	if err != nil {
		return s.friendlyErr(node, err)
	}

	if err := talosVMRefusal(action, vm, power); err != nil {
		return err
	}

	if err := callTalosVMPower(ctx, s.client.HypervisorService(), action, vm, force); err != nil {
		return s.friendlyErr(node, namedRoleErr(err))
	}

	return nil
}

func validateTalosVMVerb(action string) error {
	switch action {
	case talosVMStart, talosVMStop, talosVMReboot:
		return nil
	default:
		return fmt.Errorf("unknown virtual machine action %q (start, stop, reboot)", action)
	}
}

func validateTalosVMAction(vm, action string, force bool) error {
	if vm == "" {
		return errors.New("no virtual machine given")
	}

	if force && action == talosVMStart {
		return errors.New("only stop and reboot can be forced")
	}

	return nil
}

// errTalosVMUnknown is a VM the node has neither a status nor a spec for.
func errTalosVMUnknown(vm string) error {
	return fmt.Errorf("no virtual machine %q on this node", vm)
}

// talosVMPowerState is vm's observed power state on the node ctx targets ("" when the VM has
// a spec and no status yet).
func talosVMPowerState(ctx context.Context, c *client.Client, vm string) (string, error) {
	r, err := c.State().Get(ctx, resource.NewMetadata(hypervisorNamespace, vmStatusType, vm, resource.VersionUndefined))
	if err == nil {
		spec, err := resourceSpecMap(r)
		if err != nil {
			return "", err
		}

		return specEnum(spec, "powerState", vmPowerStates), nil
	}

	if !state.IsNotFoundError(err) {
		return "", err
	}

	// No status yet: a VM declared and never reconciled still has a spec. The spec is
	// sensitive on 1.15, a role below os:admin reads it redacted (see vmSpecType).
	_, err = c.State().Get(acceptRedacted(ctx), resource.NewMetadata(hypervisorNamespace, vmSpecType, vm, resource.VersionUndefined))
	if err == nil {
		return "", nil
	}

	if state.IsNotFoundError(err) {
		return "", errTalosVMUnknown(vm)
	}

	return "", err
}

// talosVMRefusal is what refuses action on vm in the observed power state; nil when the
// request may go ahead. An unknown state lets the node decide.
func talosVMRefusal(action, vm, power string) error {
	switch {
	case action == talosVMStart && power == vmPowerRunning:
		return fmt.Errorf("virtual machine %q is already running", vm)
	case action == talosVMStop && power == vmPowerStopped:
		return fmt.Errorf("virtual machine %q is already stopped", vm)
	case action == talosVMReboot && power == vmPowerStopped:
		return fmt.Errorf("virtual machine %q is not running: start it instead", vm)
	}

	return nil
}

func callTalosVMPower(ctx context.Context, h machineapi.HypervisorServiceClient, action, vm string, force bool) error {
	var err error

	switch action {
	case talosVMStart:
		_, err = h.Start(ctx, &machineapi.VirtualMachineStartRequest{Name: vm})
	case talosVMStop:
		_, err = h.Stop(ctx, &machineapi.VirtualMachineStopRequest{Name: vm, Force: force})
	case talosVMReboot:
		_, err = h.Reboot(ctx, &machineapi.VirtualMachineRebootRequest{Name: vm, Force: force})
	}

	return err
}

// namedRoleErr names the role a refused power call needs; other errors are left as they are.
func namedRoleErr(err error) error {
	if status.Code(err) == codes.PermissionDenied {
		return fmt.Errorf("needs the %s role (or os:admin): %s", talosVMPowerRole, status.Convert(err).Message())
	}

	return err
}
