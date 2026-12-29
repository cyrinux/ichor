package ichorgo

import (
	"context"
	"errors"
	"net/http"
	"slices"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/siderolabs/talos/pkg/machinery/config/machine"
)

const (
	sampleHeimdallVersion = "v1.15.0-heimdall.3"
	sampleHeimdallRelease = "https://github.com/HeimdallOS/heimdall/releases/download/" + sampleHeimdallVersion + "/"
)

func TestBuildBootMediaHeimdall(t *testing.T) {
	plain := heimdallInstallerRepo + ":" + sampleHeimdallVersion
	factory := factoryHost + "/metal-installer/" + sampleSchematic + ":" + sampleHeimdallVersion

	cases := []struct {
		name         string
		src          bootSource
		arch         string
		secureBoot   bool
		wantErr      string
		wantWarnings []string // substrings, in order
	}{
		{name: "plain installer", src: bootSource{node: "worker-1", version: sampleHeimdallVersion, arch: "amd64", image: plain},
			wantWarnings: []string{"HeimdallOS release media: plain image, no system extensions"}},
		{name: "template with a factory schematic", src: bootSource{node: "worker-1", version: sampleHeimdallVersion, arch: "amd64", image: factory},
			wantWarnings: []string{"plain image", "worker-1 installs " + factory + ": the new machine will not have its extensions"}},
		{name: "running past its install image", src: bootSource{node: "worker-1", version: sampleHeimdallVersion, arch: "amd64", image: heimdallInstallerRepo + ":v1.15.0-heimdall.1"},
			wantWarnings: []string{"runs " + sampleHeimdallVersion + " but its install image is v1.15.0-heimdall.1", "plain image"}},
		{name: "version from the tag", src: bootSource{node: "worker-1", image: plain},
			wantWarnings: []string{"plain image"}},
		{name: "arm64 asked", src: bootSource{node: "worker-1", version: sampleHeimdallVersion, arch: "amd64", image: plain}, arch: "arm64",
			wantErr: "HeimdallOS " + sampleHeimdallVersion + " publishes amd64 media only"},
		{name: "arm64 template", src: bootSource{node: "worker-1", version: sampleHeimdallVersion, arch: "arm64", image: plain},
			wantErr: "publishes amd64 media only"},
		{name: "secure boot", src: bootSource{node: "worker-1", version: sampleHeimdallVersion, arch: "amd64", image: plain}, secureBoot: true,
			wantErr: "HeimdallOS publishes no Secure Boot media"},
	}

	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			m, err := buildBootMedia(c.src, c.arch, c.secureBoot)
			if c.wantErr != "" {
				if err == nil || !strings.Contains(err.Error(), c.wantErr) {
					t.Fatalf("err = %v, want %q", err, c.wantErr)
				}

				return
			}

			if err != nil {
				t.Fatal(err)
			}

			want := bootLinks{
				ISO:       sampleHeimdallRelease + "metal-amd64.iso",
				Kernel:    sampleHeimdallRelease + "vmlinuz-amd64",
				Initramfs: sampleHeimdallRelease + "initramfs-amd64.xz",
			}
			if m.bootLinks != want || m.TalosVersion != sampleHeimdallVersion || m.Arch != bootArchAMD64 {
				t.Errorf("media = %+v", m)
			}

			if m.Schematic != "" || m.SchematicSource != "" || m.BooterDocker != "" || m.BooterPodman != "" || m.Omni != nil {
				t.Errorf("factory fields set: %+v", m)
			}

			if len(m.Warnings) != len(c.wantWarnings) {
				t.Fatalf("warnings = %q, want %q", m.Warnings, c.wantWarnings)
			}

			for i, w := range c.wantWarnings {
				if !strings.Contains(m.Warnings[i], w) {
					t.Errorf("warning %d = %q, want %q", i, m.Warnings[i], w)
				}
			}
		})
	}
}

// The apps decode the same JSON for both systems: blank strings, never missing keys or null.
func TestHeimdallBootMediaJSON(t *testing.T) {
	m, err := buildBootMedia(bootSource{node: "worker-1", version: sampleHeimdallVersion, image: heimdallInstallerRepo + ":" + sampleHeimdallVersion}, "", false)
	if err != nil {
		t.Fatal(err)
	}

	out, err := toJSON(m)
	if err != nil {
		t.Fatal(err)
	}

	for _, key := range []string{`"schematic":""`, `"schematicSource":""`, `"ipxe":""`, `"cmdline":""`, `"booterDocker":""`, `"booterPodman":""`, `"omni":null`} {
		if !strings.Contains(out, key) {
			t.Errorf("JSON lacks %s: %s", key, out)
		}
	}
}

func TestCloudImageSupported(t *testing.T) {
	if err := cloudImageSupported("v1.14.4"); err != nil {
		t.Errorf("Talos refused: %v", err)
	}

	err := cloudImageSupported(sampleHeimdallVersion)
	if err == nil || !strings.Contains(err.Error(), "HeimdallOS publishes no cloud images") {
		t.Errorf("HeimdallOS: %v", err)
	}

	if _, err := talosCloudImages(context.Background(), sampleHeimdallVersion); err == nil || !strings.Contains(err.Error(), "no cloud images") {
		t.Errorf("official AMIs of HeimdallOS: %v", err)
	}
}

func TestCloudUserDataHeimdallHasNoImages(t *testing.T) {
	media, err := buildBootMedia(bootSource{node: "worker-1", version: sampleHeimdallVersion, image: heimdallInstallerRepo + ":" + sampleHeimdallVersion}, "", false)
	if err != nil {
		t.Fatal(err)
	}

	var d cloudUserData

	d.withImages(media)

	if len(d.Images) != 0 || d.Images == nil || d.TalosVersion != sampleHeimdallVersion {
		t.Errorf("images = %+v, version %q", d.Images, d.TalosVersion)
	}

	if !slices.ContainsFunc(d.Warnings, func(w string) bool { return strings.Contains(w, "HeimdallOS publishes no cloud images") }) {
		t.Errorf("warnings = %q", d.Warnings)
	}
}

// refusingTransport fails the test on any request: nothing may reach a cloud provider.
type refusingTransport struct {
	t     *testing.T
	calls atomic.Int32
}

func (r *refusingTransport) RoundTrip(req *http.Request) (*http.Response, error) {
	r.calls.Add(1)
	r.t.Errorf("cloud request before the refusal: %s %s", req.Method, req.URL)

	return nil, errors.New("refused by the test")
}

// Every image run refuses a HeimdallOS template before its first cloud request: nothing
// billable starts.
func TestCloudImageRunsRefuseHeimdallBeforeAnyRequest(t *testing.T) {
	runs := map[string]func(cfg string, rec *joinRecorder) *JoinRun{
		"hetzner": func(cfg string, rec *joinRecorder) *JoinRun {
			return (&fakeHetznerImage{}).snapshotRun(cfg, rec).start(time.Minute)
		},
		"aws":      func(cfg string, rec *joinRecorder) *JoinRun { return awsImageTestRun(cfg, rec).start(time.Minute) },
		"azure":    func(cfg string, rec *joinRecorder) *JoinRun { return azureImageTestRun(cfg, rec).start(time.Minute) },
		"gcp":      func(cfg string, rec *joinRecorder) *JoinRun { return gcpImageTestRun(t, cfg, rec).start(time.Minute) },
		"scaleway": func(cfg string, rec *joinRecorder) *JoinRun { return scwImageTestRun(cfg, rec).start(time.Minute) },
		"ovh": func(cfg string, rec *joinRecorder) *JoinRun {
			return (&fakeOVHImage{}).imageRun(cfg, rec).start(time.Minute)
		},
	}

	for name, start := range runs {
		t.Run(name, func(t *testing.T) {
			withDataDir(t)

			talos, cfg, _ := joinCluster(t, machine.TypeWorker)
			talos.setVersion(joinTemplateNode, sampleHeimdallVersion)

			transport := &refusingTransport{t: t}
			saved := cloudHTTP
			cloudHTTP = func() *http.Client { return &http.Client{Transport: transport} }

			t.Cleanup(func() { cloudHTTP = saved })

			rec := newJoinRecorder()
			start(cfg, rec)

			if _, msg, _ := rec.wait(t); !strings.Contains(msg, "HeimdallOS publishes no cloud images") {
				t.Errorf("error = %q", msg)
			}

			if n := transport.calls.Load(); n != 0 {
				t.Errorf("%d cloud requests", n)
			}
		})
	}
}
