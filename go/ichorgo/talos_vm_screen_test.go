package ichorgo

import (
	"bytes"
	"image/png"
	"strings"
	"testing"

	"github.com/siderolabs/talos/pkg/machinery/config/machine"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// fakePNG is a small valid PNG, split in three chunks the way a node streams it.
func fakePNGChunks(t *testing.T) ([]byte, [][]byte) {
	t.Helper()

	img, err := demoScreenPNG()
	if err != nil {
		t.Fatal(err)
	}

	third := len(img) / 3

	return img, [][]byte{img[:third], img[third : 2*third], img[2*third:]}
}

func TestNodeVMScreen(t *testing.T) {
	const node = "192.0.2.71"

	img, chunks := fakePNGChunks(t)

	tests := []struct {
		name             string
		vm               string
		width, height    int
		screen           fakeVMScreen
		version          string
		want             []byte
		wantErr          string
		wantW, wantH     uint32
		wantNoScreenCall bool
	}{
		{name: "chunks joined", vm: "web", width: 800, height: 600, screen: fakeVMScreen{chunks: chunks}, want: img, wantW: 800, wantH: 600},
		{name: "no bound means 1280", vm: "web", screen: fakeVMScreen{chunks: chunks}, want: img, wantW: 1280, wantH: 1280},
		{name: "negative bound means 1280", vm: "web", width: -1, height: 300, screen: fakeVMScreen{chunks: chunks}, want: img, wantW: 1280, wantH: 300},
		{
			name: "error after the first chunk discards", vm: "web",
			screen:  fakeVMScreen{chunks: chunks[:1], errAfter: status.Error(codes.Internal, "display went away")},
			wantErr: "display went away", wantW: 1280, wantH: 1280,
		},
		{
			name: "oversize refused", vm: "web",
			screen:  fakeVMScreen{chunks: [][]byte{append(append([]byte{}, pngSignature...), make([]byte, talosVMScreenMaxBytes)...)}},
			wantErr: "larger than 8 MiB", wantW: 1280, wantH: 1280,
		},
		{name: "not a PNG", vm: "web", screen: fakeVMScreen{chunks: [][]byte{[]byte("GIF89a")}}, wantErr: "did not answer a PNG", wantW: 1280, wantH: 1280},
		{
			name: "role below os:admin", vm: "web",
			screen:  fakeVMScreen{err: status.Error(codes.PermissionDenied, "not authorized")},
			wantErr: "needs the os:admin role", wantW: 1280, wantH: 1280,
		},
		{name: "stopped VM refused", vm: "idle", wantErr: `virtual machine "idle" is not running`, wantNoScreenCall: true},
		{name: "VM without a status refused", vm: "fresh", wantErr: `virtual machine "fresh" is not running`, wantNoScreenCall: true},
		{name: "unknown VM refused", vm: "ghost", wantErr: `no virtual machine "ghost" on this node`, wantNoScreenCall: true},
		{name: "no VM named", vm: " ", wantErr: "no virtual machine given", wantNoScreenCall: true},
		{name: "Talos 1.14", vm: "web", version: "v1.14.7", wantErr: "needs Talos v1.15 or newer", wantNoScreenCall: true},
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
				f = newFakeTalos()
				f.addNode(t, node, tt.version, machine.TypeWorker)
				cfg = f.start(t, node)
			}

			f.screen = tt.screen

			got, err := NodeVMScreen(cfg, "fake", node, tt.vm, tt.width, tt.height)

			if tt.wantErr != "" {
				if err == nil || !strings.Contains(err.Error(), tt.wantErr) {
					t.Fatalf("err = %v, want %q", err, tt.wantErr)
				}

				if got != nil {
					t.Errorf("a failed call returned %d bytes", len(got))
				}
			} else if err != nil || !bytes.Equal(got, tt.want) {
				t.Fatalf("got %d bytes, err %v; want %d bytes", len(got), err, len(tt.want))
			}

			requests := f.screenRequestsSeen()
			if tt.wantNoScreenCall {
				if len(requests) != 0 {
					t.Errorf("a refused call reached the node: %+v", requests)
				}

				return
			}

			want := fakeVMScreenRequest{node: nodeKey(node), vm: tt.vm, maxWidth: tt.wantW, maxHeight: tt.wantH}
			if len(requests) != 1 || requests[0] != want {
				t.Errorf("requests = %+v, want %+v", requests, want)
			}

			// A read: nothing in the audit log.
			if entries := readAudit(t, "fake", "vm-screen"); len(entries) != 0 {
				t.Errorf("audit = %+v", entries)
			}
		})
	}
}

// Screenshot mode never shows the guest's screen: the sample image comes back and the node
// is not asked for one.
func TestNodeVMScreenScreenshotMode(t *testing.T) {
	withDataDir(t)

	const node = "192.0.2.72"

	f, cfg := vmPowerNode(t, node, "v1.15.0")
	_, chunks := fakePNGChunks(t)
	f.screen = fakeVMScreen{chunks: [][]byte{append(append([]byte{}, chunks[0]...), []byte("guest")...)}}

	SetPrivacyMask(true, "")
	t.Cleanup(func() { SetPrivacyMask(false, "") })

	got, err := NodeVMScreen(cfg, "fake", node, "web", 0, 0)
	if err != nil {
		t.Fatal(err)
	}

	want, _ := demoScreenPNG()
	if !bytes.Equal(got, want) {
		t.Errorf("screenshot mode returned %d bytes, not the sample image", len(got))
	}

	if r := f.screenRequestsSeen(); len(r) != 0 {
		t.Errorf("screenshot mode asked the node: %+v", r)
	}
}

func TestNodeVMScreenDemo(t *testing.T) {
	yaml := demoConfigForTest(t)
	host := demoVMHostNode(t)

	got, err := NodeVMScreen(yaml, "", host, "build-runner", 0, 0)
	if err != nil {
		t.Fatal(err)
	}

	img, err := png.Decode(bytes.NewReader(got))
	if err != nil {
		t.Fatalf("the demo screen is not a PNG: %v", err)
	}

	if b := img.Bounds(); b.Dx() < 320 || b.Dy() < 200 {
		t.Errorf("demo screen is %v", b)
	}

	for vm, want := range map[string]string{"legacy-app": "is not running", "ghost": `no virtual machine "ghost"`} {
		if _, err := NodeVMScreen(yaml, "", host, vm, 0, 0); err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("%s: err = %v, want %q", vm, err, want)
		}
	}
}
