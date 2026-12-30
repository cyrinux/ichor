package ichorgo

import (
	"bytes"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/siderolabs/talos/pkg/machinery/config/machine"
	"google.golang.org/grpc/codes"
	"google.golang.org/grpc/status"
)

// waitOutput waits until the shell printed want.
func (l *shellRecorder) waitOutput(t *testing.T, want string) {
	t.Helper()

	deadline := time.Now().Add(5 * time.Second)

	for time.Now().Before(deadline) {
		l.mu.Lock()
		got := l.output.String()
		l.mu.Unlock()

		if strings.Contains(got, want) {
			return
		}

		time.Sleep(10 * time.Millisecond)
	}

	t.Fatalf("output never showed %q", want)
}

func TestStartNodeVMConsoleRoundTrip(t *testing.T) {
	withDataDir(t)

	const node = "192.0.2.71"

	f, cfg := vmPowerNode(t, node, "v1.15.0")
	l := newShellRecorder()

	d := StartNodeVMConsole(cfg, "fake", node, " web ", l)
	l.waitOutput(t, "console of web")

	d.Write([]byte("uname\r"))
	l.waitOutput(t, "uname\r")

	d.Resize(80, 24) // dropped: a serial console has no size
	d.Write([]byte("exit\r"))
	l.wait(t)

	if l.code != 0 || l.message != talosVMConsoleEnded {
		t.Errorf("exit = %d %q", l.code, l.message)
	}

	seen := f.consoleSeen()
	if strings.Join(seen.attaches, ",") != "web" || len(seen.frames) != 2 {
		t.Errorf("console = %+v", seen)
	}

	entries := readAudit(t, "fake", "vm-console")
	if len(entries) != 1 || entries[0].Node != node || entries[0].Object != "web" || entries[0].Outcome != auditOK {
		t.Errorf("audit = %+v", entries)
	}
}

// One session per VM: a second attach is told the console is in use, and closing the first
// one frees it.
func TestStartNodeVMConsoleOneSession(t *testing.T) {
	withDataDir(t)

	const node = "192.0.2.72"

	f, cfg := vmPowerNode(t, node, "v1.15.0")

	first := newShellRecorder()
	d := StartNodeVMConsole(cfg, "fake", node, "web", first)
	first.waitOutput(t, "console of web")

	second := newShellRecorder()
	StartNodeVMConsole(cfg, "fake", node, "web", second)
	second.wait(t)

	if second.code != -1 || !strings.Contains(second.message, `the console of "web" is in use`) {
		t.Errorf("second attach = %d %q", second.code, second.message)
	}

	d.Close()
	first.wait(t)

	if first.message != "closed" {
		t.Errorf("first exit = %q", first.message)
	}

	deadline := time.Now().Add(5 * time.Second)
	for len(f.consoleSeen().busy) > 0 {
		if time.Now().After(deadline) {
			t.Fatal("closing the session never freed the console")
		}

		time.Sleep(10 * time.Millisecond)
	}

	third := newShellRecorder()
	StartNodeVMConsole(cfg, "fake", node, "web", third).Close()
	third.wait(t)

	e := readAudit(t, "fake", "vm-console")
	if refused := slices.IndexFunc(e, func(a auditEntry) bool { return strings.Contains(a.Error, "in use") }); len(e) != 3 || refused < 0 {
		t.Errorf("audit = %+v", e)
	}
}

// Typed input longer than a frame the node takes goes in 64 KiB frames.
func TestStartNodeVMConsoleSplitsInput(t *testing.T) {
	withDataDir(t)

	const node = "192.0.2.73"

	f, cfg := vmPowerNode(t, node, "v1.15.0")
	l := newShellRecorder()

	d := StartNodeVMConsole(cfg, "fake", node, "web", l)
	l.waitOutput(t, "console of web")

	d.Write(bytes.Repeat([]byte("a"), talosVMConsoleFrame+10))
	l.waitOutput(t, strings.Repeat("a", 10))
	d.Close()
	l.wait(t)

	if frames := f.consoleSeen().frames; len(frames) != 2 || frames[0] != talosVMConsoleFrame || frames[1] != 10 {
		t.Errorf("frames = %v", frames)
	}
}

func TestStartNodeVMConsoleRefusals(t *testing.T) {
	const node = "192.0.2.74"

	tests := []struct {
		name, vm, version string
		nodeErr           error
		want              string
	}{
		{name: "stopped VM", vm: "idle", want: `virtual machine "idle" is not running: start it first`},
		{name: "unknown VM", vm: "ghost", want: `no virtual machine "ghost" on this node`},
		{name: "no VM named", vm: " ", want: "no virtual machine given"},
		{name: "Talos 1.14", vm: "web", version: "v1.14.7", want: "needs Talos v1.15 or newer"},
		{
			name: "role below os:admin", vm: "web", nodeErr: status.Error(codes.PermissionDenied, "not authorized"),
			want: "needs the os:admin role",
		},
		{
			name: "VM went down meanwhile", vm: "web", nodeErr: status.Error(codes.FailedPrecondition, "domain is not running"),
			want: `virtual machine "web" is not running`,
		},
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

			f.console.err = tt.nodeErr

			l := newShellRecorder()
			StartNodeVMConsole(cfg, "fake", node, tt.vm, l)
			l.wait(t)

			if l.code != -1 || !strings.Contains(l.message, tt.want) {
				t.Fatalf("exit = %d %q, want %q", l.code, l.message, tt.want)
			}

			if seen := f.consoleSeen(); len(seen.attaches) != 0 {
				t.Errorf("a refused console was attached: %+v", seen)
			}
		})
	}
}

func TestStartNodeVMConsoleDemo(t *testing.T) {
	withDataDir(t)

	yaml := demoConfigForTest(t)
	l := newShellRecorder()

	StartNodeVMConsole(yaml, "", demoVMHostNode(t), "build-runner", l)
	l.wait(t)

	if l.code != -1 || l.message != errDemoUnavailable.Error() {
		t.Errorf("exit = %d %q", l.code, l.message)
	}
}

// demoVMHostNode is the address of the demo node that runs the demo VMs.
func demoVMHostNode(t *testing.T) string {
	t.Helper()

	for _, n := range demoNodes() {
		if n.Hostname == demoVMHost {
			return n.Node
		}
	}

	t.Fatal("no demo VM host")

	return ""
}
