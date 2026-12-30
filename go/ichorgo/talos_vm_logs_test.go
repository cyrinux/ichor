package ichorgo

import (
	"strings"
	"testing"
	"time"

	machineapi "github.com/siderolabs/talos/pkg/machinery/api/machine"
	"github.com/siderolabs/talos/pkg/machinery/config/machine"
	"github.com/siderolabs/talos/pkg/machinery/constants"
)

// logRequestsSeen are the Logs requests the fake received.
func (f *fakeTalos) logRequestsSeen() []*machineapi.LogsRequest {
	f.mu.Lock()
	defer f.mu.Unlock()

	return append([]*machineapi.LogsRequest(nil), f.logRequests...)
}

// wantVMLogRequest checks the one request the fake got asks vm's serial log.
func wantVMLogRequest(t *testing.T, f *fakeTalos, vm string, follow bool, tail int32) {
	t.Helper()

	reqs := f.logRequestsSeen()
	if len(reqs) != 1 {
		t.Fatalf("log requests = %v", reqs)
	}

	r := reqs[0]
	if r.GetKind() != machineapi.LogKind_LOG_KIND_VM || r.GetNamespace() != constants.SystemContainerdNamespace ||
		r.GetId() != vm || r.GetFollow() != follow || r.GetTailLines() != tail {
		t.Errorf("request = %v", r)
	}
}

func TestNodeVMLogs(t *testing.T) {
	const node = "192.0.2.81"

	f, cfg := vmPowerNode(t, node, "v1.15.0")

	out, err := NodeVMLogs(cfg, "fake", node, " web ", 50)
	got := decodeJSON[logTail](t, out, err)

	if strings.Join(got.Lines, "|") != "log line of web" {
		t.Errorf("lines = %q", got.Lines)
	}

	wantVMLogRequest(t, f, "web", false, 50)
}

func TestNodeVMLogsRefusals(t *testing.T) {
	const node = "192.0.2.82"

	tests := []struct {
		name, vm, version, failLogs string
		want                        string
	}{
		{name: "no VM named", vm: "", want: "no virtual machine given"},
		{name: "Talos 1.14", vm: "web", version: "v1.14.7", want: "needs Talos v1.15 or newer"},
		{name: "no log on the node", vm: "ghost", failLogs: "ghost", want: `no virtual machine "ghost" on this node`},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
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

			f.failLogs = tt.failLogs

			_, err := NodeVMLogs(cfg, "fake", node, tt.vm, 10)
			if err == nil || !strings.Contains(err.Error(), tt.want) {
				t.Fatalf("err = %v, want %q", err, tt.want)
			}
		})
	}
}

func TestStartNodeVMLogFollow(t *testing.T) {
	const node = "192.0.2.83"

	f, cfg := vmPowerNode(t, node, "v1.15.0")
	l := demoLogListener{make(chan string, 10), make(chan string, 1)}

	StartNodeVMLogFollow(cfg, "fake", node, "web", 20, l)

	select {
	case line := <-l.lines:
		if line != "log line of web" {
			t.Errorf("line = %q", line)
		}
	case <-time.After(5 * time.Second):
		t.Fatal("no line")
	}

	if done := <-l.done; done != "" {
		t.Errorf("done = %q", done)
	}

	wantVMLogRequest(t, f, "web", true, 20)
}

func TestNodeVMLogsDemo(t *testing.T) {
	yaml := demoConfigForTest(t)
	host := demoVMHostNode(t)

	out, err := NodeVMLogs(yaml, "", host, "build-runner", 3)
	got := decodeJSON[logTail](t, out, err)

	if len(got.Lines) != 3 || got.Lines[2] != "build-runner login: " || !got.Truncated {
		t.Errorf("demo log = %+v", got)
	}

	if _, err := NodeVMLogs(yaml, "", host, "ghost", 10); err == nil || !strings.Contains(err.Error(), `no virtual machine "ghost"`) {
		t.Errorf("unknown demo VM: %v", err)
	}

	l := demoLogListener{make(chan string, 64), make(chan string, 1)}
	run := StartNodeVMLogFollow(yaml, "", host, "build-runner", 0, l)

	for range demoVMBootLog {
		select {
		case <-l.lines:
		case <-time.After(time.Second):
			t.Fatal("the demo boot log stopped short")
		}
	}

	run.Cancel()

	if done := <-l.done; done != "" {
		t.Errorf("done = %q", done)
	}
}
