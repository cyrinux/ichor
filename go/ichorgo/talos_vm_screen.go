package ichorgo

import (
	"bytes"
	"context"
	"errors"
	"fmt"
	"image"
	"image/color"
	"image/png"
	"io"
	"slices"
	"strings"
	"time"

	"github.com/siderolabs/talos/pkg/machinery/api/common"
	machineapi "github.com/siderolabs/talos/pkg/machinery/api/machine"
)

// The screen of a Talos virtual machine (Talos 1.15), like `talosctl hypervisor screenshot`:
// HypervisorService.Screenshot streams one PNG of a running VM's display (os:admin). It
// answers "boot loader, login prompt or panic" when the guest has no serial terminal. It is
// a read: no audit entry, and the image is never logged nor written to disk here. Called
// "screen" everywhere to keep it apart from the app's screenshot mode (the privacy mask).

const (
	// talosVMScreenSide is the bound used when the apps pass none: the node scales the
	// image down to fit, keeping its ratio, and never enlarges it.
	talosVMScreenSide = 1280
	// talosVMScreenMaxBytes is the largest image accepted; reading stops there.
	talosVMScreenMaxBytes = 8 << 20
	// talosVMScreenTimeout bounds the whole call, stream included.
	talosVMScreenTimeout = 30 * time.Second
)

// pngSignature starts every PNG file.
var pngSignature = []byte("\x89PNG\r\n\x1a\n")

// errTalosVMScreenTooLarge refuses an image above talosVMScreenMaxBytes.
var errTalosVMScreenTooLarge = fmt.Errorf("the screen image is larger than %d MiB: not shown", talosVMScreenMaxBytes>>20)

// NodeVMScreen returns a PNG of the display of the running Talos virtual machine vm on node,
// scaled down to fit maxWidth × maxHeight (0 or less means 1280), like `talosctl hypervisor
// screenshot` (os:admin). An unknown or stopped VM is refused before the call; a stream that
// fails part way returns no bytes. The demo cluster, and screenshot mode, answer a sample image.
func NodeVMScreen(configYAML, contextName, node, vm string, maxWidth, maxHeight int) (out []byte, err error) {
	defer maskErr(&err)

	contextName, node = unmaskTarget(configYAML, contextName, node)
	vm = privacy.unmaskText(strings.TrimSpace(vm))

	if vm == "" {
		return nil, errors.New("no virtual machine given")
	}

	if isDemoContext(configYAML, contextName) {
		return demoVMScreen(configYAML, contextName, node, vm)
	}

	return withNodeSession(configYAML, contextName, node, talosVMScreenTimeout, func(ctx context.Context, s *session) ([]byte, error) {
		if err := checkTalosVMScreen(ctx, s, node, vm); err != nil {
			return nil, err
		}

		// Screenshot mode never shows a guest's screen, not even masked.
		if privacy.isEnabled() {
			return demoScreenPNG()
		}

		req := &machineapi.VirtualMachineScreenshotRequest{
			Name: vm, MaxWidth: talosVMScreenBound(maxWidth), MaxHeight: talosVMScreenBound(maxHeight),
		}

		stream, err := s.client.HypervisorService().Screenshot(ctx, req)
		if err != nil {
			return nil, s.friendlyErr(node, talosVMConsoleErr(vm, err))
		}

		img, err := readTalosVMScreen(stream.Recv)
		if err != nil {
			return nil, s.friendlyErr(node, talosVMConsoleErr(vm, err))
		}

		return img, nil
	})
}

// checkTalosVMScreen refuses, before the call, a node without the hypervisor, an unknown VM
// and a VM that is not running (ctx targets node).
func checkTalosVMScreen(ctx context.Context, s *session, node, vm string) error {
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

	if power != vmPowerRunning {
		return errTalosVMNotRunning(vm)
	}

	return nil
}

// talosVMScreenBound is a side bound for the request: 0 or less means talosVMScreenSide.
func talosVMScreenBound(side int) uint32 {
	if side <= 0 {
		return talosVMScreenSide
	}

	return uint32(min(side, 1<<16)) //nolint:gosec // bounded above
}

// readTalosVMScreen joins the stream's chunks until it ends cleanly. An error after the first
// chunk discards everything received; an image above the cap is refused as soon as it passes
// it; what arrived must be a PNG.
func readTalosVMScreen(recv func() (*common.Data, error)) ([]byte, error) {
	var buf bytes.Buffer

	for {
		msg, err := recv()
		if errors.Is(err, io.EOF) {
			break
		}

		if err != nil {
			return nil, err
		}

		if buf.Len()+len(msg.GetBytes()) > talosVMScreenMaxBytes {
			return nil, errTalosVMScreenTooLarge
		}

		buf.Write(msg.GetBytes())
	}

	if !bytes.HasPrefix(buf.Bytes(), pngSignature) {
		return nil, errors.New("the node did not answer a PNG image")
	}

	return buf.Bytes(), nil
}

// demoVMScreen is NodeVMScreen on the demo cluster: the sample image for a running demo VM,
// the same refusals as a real node otherwise.
func demoVMScreen(configYAML, contextName, node, vm string) ([]byte, error) {
	if _, _, err := resolveContext(configYAML, contextName); err != nil {
		return nil, err
	}

	nodes := demoNodes()

	i := slices.IndexFunc(nodes, func(n nodeOverview) bool { return n.Node == node })
	if i < 0 {
		return nil, errors.New("node is not part of the demo cluster")
	}

	vms := demoNodeVMs(nodes[i]).VMs

	j := slices.IndexFunc(vms, func(v talosVM) bool { return v.Name == vm })
	if j < 0 {
		return nil, errTalosVMUnknown(vm)
	}

	if !vms[j].Running {
		return nil, errTalosVMNotRunning(vm)
	}

	return demoScreenPNG()
}

// demoScreenPNG draws the sample screen: a dark console with a few light lines of "text",
// built in code so no binary file sits in the repository.
func demoScreenPNG() ([]byte, error) {
	const width, height = 640, 400

	img := image.NewRGBA(image.Rect(0, 0, width, height))
	background := color.RGBA{R: 0x12, G: 0x14, B: 0x18, A: 0xff}
	text := color.RGBA{R: 0xc8, G: 0xcc, B: 0xd4, A: 0xff}

	for y := range height {
		for x := range width {
			img.Set(x, y, background)
		}
	}

	// Line lengths of a boot log ending at a login prompt, in characters of 8 px.
	lines := []int{52, 38, 61, 44, 57, 29, 48, 0, 18}

	for row, chars := range lines {
		top := 24 + row*20
		for y := top; y < top+8; y++ {
			for x := 24; x < 24+chars*8 && x < width-24; x++ {
				img.Set(x, y, text)
			}
		}
	}

	var buf bytes.Buffer
	if err := png.Encode(&buf, img); err != nil {
		return nil, err
	}

	return buf.Bytes(), nil
}
