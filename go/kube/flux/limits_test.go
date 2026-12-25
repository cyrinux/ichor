package flux

import (
	"archive/tar"
	"bytes"
	"compress/gzip"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strings"
	"testing"
	"time"

	"github.com/cyrinux/ichor/go/kube"
	"github.com/cyrinux/ichor/go/kube/kubetest"
)

func TestLevels(t *testing.T) {
	cond := func(typ, status, reason string) kube.Condition {
		return kube.Condition{Type: typ, Status: status, Reason: reason}
	}

	for _, tc := range []struct {
		name      string
		suspended bool
		conds     kube.Conditions
		want      string
	}{
		{"nothing said yet", false, nil, kube.HealthWarning},
		{"ready", false, kube.Conditions{cond("Ready", "True", "")}, kube.HealthOK},
		{"suspended, whatever it was", true, kube.Conditions{cond("Ready", "False", "BuildFailed"), cond("Stalled", "True", "")}, kube.HealthIdle},
		{"stalled", false, kube.Conditions{cond("Ready", "True", ""), cond("Stalled", "True", "")}, kube.HealthCritical},
		{"failed", false, kube.Conditions{cond("Ready", "False", "BuildFailed")}, kube.HealthCritical},
		{"failed, trying again", false, kube.Conditions{cond("Ready", "False", "BuildFailed"), cond("Reconciling", "True", "")}, kube.HealthWarning},
		{"waits for another", false, kube.Conditions{cond("Ready", "False", "DependencyNotReady")}, kube.HealthWarning},
		{"on its way", false, kube.Conditions{cond("Ready", "False", "Progressing")}, kube.HealthWarning},
		{"unknown", false, kube.Conditions{cond("Ready", "Unknown", "BuildFailed")}, kube.HealthWarning},
	} {
		if got := level(tc.suspended, tc.conds); got != tc.want {
			t.Errorf("%s: %s, want %s", tc.name, got, tc.want)
		}
	}
}

func TestProgressMessages(t *testing.T) {
	for _, tc := range []struct {
		name, status string
		want         Progress
	}{
		{"what it is doing", `[{"type":"Ready","status":"Unknown","message":"old"},{"type":"Reconciling","status":"True","message":"building"}]`, Progress{Phase: FollowReconciling, Message: "building"}},
		{"nothing to say", `[{"type":"Ready","status":"Unknown","message":"old"},{"type":"Reconciling","status":"True"}]`, Progress{Phase: FollowReconciling, Message: "old"}},
		{"not at it any more", `[{"type":"Ready","status":"Unknown","message":"old"},{"type":"Reconciling","status":"False","message":"built"}]`, Progress{Phase: FollowReconciling, Message: "old"}},
		{"no Ready yet", `[]`, Progress{Phase: FollowReconciling}},
		{"failed", `[{"type":"Ready","status":"False","message":"boom"}]`, Progress{Phase: FollowFailed, Message: "boom"}},
	} {
		var o followObject
		if err := json.Unmarshal([]byte(`{"status":{"conditions":`+tc.status+`}}`), &o); err != nil {
			t.Fatal(err)
		}

		if got := progressOf(o); got != tc.want {
			t.Errorf("%s: %+v, want %+v", tc.name, got, tc.want)
		}
	}
}

func TestLocalRelativePaths(t *testing.T) {
	for p, want := range map[string]bool{
		"components/a":                  true,
		"../shared":                     true,
		"github.com.internal/a":         true,
		"git@":                          true, // the prefix alone names nothing remote
		"git@x":                         false,
		"GitHub.com/org/repo":           false,
		"github.com:org/repo":           false,
		"gh:org/repo":                   false,
		"git::https://git.example.org/": false,
		"ssh://git.example.org/x":       false,
		"https://example.org/x":         false,
		"http://example.org/x":          false,
		"/etc":                          false,
		"file:///etc":                   false,
		"file://etc":                    true,
	} {
		if got := IsLocalRelativePath(p); got != want {
			t.Errorf("%q: %v", p, got)
		}
	}
}

func TestStoragePathWithoutAValue(t *testing.T) {
	if got := storagePath([]string{"--storage-path"}); got != storageDefault {
		t.Errorf("got %q", got)
	}

	if got := storagePath([]string{"--storage-path", "/a", "--storage-path", "/b"}); got != "/a" {
		t.Errorf("got %q", got)
	}
}

func TestArtifactURLs(t *testing.T) {
	for _, bad := range []string{"", "http://", "http://%zz/x", "http://source-controller/x", "http://source-controller./x"} {
		if srv, err := parseArtifactURL(bad); err == nil {
			t.Errorf("%q read as %+v", bad, srv)
		}
	}

	if srv, err := parseArtifactURL("http://sc.ns/x"); err != nil || srv != (artifactServer{namespace: "ns", service: "sc", port: "80"}) {
		t.Errorf("two labels: %+v, %v", srv, err)
	}
}

// tarballOf is a gzipped tar of n empty files, a file of one byte, then one whose header says size
// bytes follow and that is cut short (neither of the two when size is negative).
func tarballOf(t *testing.T, n int, size int64) []byte {
	t.Helper()

	var out bytes.Buffer

	gz, _ := gzip.NewWriterLevel(&out, gzip.BestSpeed) //nolint:errcheck
	tw := tar.NewWriter(gz)

	header := func(name string, size int64, kind byte) {
		if err := tw.WriteHeader(&tar.Header{Name: name, Size: size, Mode: 0o644, Typeflag: kind}); err != nil {
			t.Fatal(err)
		}
	}

	header("dir/", 0, tar.TypeDir) // not a file: not counted

	for i := range n {
		header(fmt.Sprintf("f%d", i), 0, tar.TypeReg)
	}

	if size >= 0 {
		header("one", 1, tar.TypeReg)

		if _, err := tw.Write([]byte("x")); err != nil {
			t.Fatal(err)
		}

		header("big", size, tar.TypeReg)
	}

	_ = tw.Flush()
	_ = gz.Close()

	return out.Bytes()
}

func TestUntarLimits(t *testing.T) {
	const tooLarge = "larger than the app unpacks (20000 files, 128 MiB)"

	files := 0
	count := func(string, []byte) error { files++; return nil }

	if err := UntarArtifact(tarballOf(t, ArtifactMaxFiles, -1), count, SourceRoot); err != nil || files != ArtifactMaxFiles {
		t.Errorf("as many files as allowed: %d, %v", files, err)
	}

	if err := UntarArtifact(tarballOf(t, ArtifactMaxFiles+1, -1), count, SourceRoot); err == nil || !strings.Contains(err.Error(), tooLarge) {
		t.Errorf("a file too many: %v", err)
	}

	// Refused on what the headers say of all the files together, before the content is read.
	if err := UntarArtifact(tarballOf(t, 0, ArtifactMaxUnpacked), count, SourceRoot); err == nil || !strings.Contains(err.Error(), tooLarge) {
		t.Errorf("a byte too many: %v", err)
	}

	if err := UntarArtifact(tarballOf(t, 0, 10), count, SourceRoot); err == nil || strings.Contains(err.Error(), tooLarge) {
		t.Errorf("a file cut short: %v", err)
	}

	boom := errors.New("disk full")
	if err := UntarArtifact(tarballOf(t, 1, -1), func(string, []byte) error { return boom }, SourceRoot); !errors.Is(err, boom) {
		t.Errorf("a write that fails: %v", err)
	}
}

func TestDriftMessageIsClipped(t *testing.T) {
	for _, tc := range []struct{ name, message, want string }{
		{"exactly the limit", strings.Repeat("x", driftMessageLimit), strings.Repeat("x", driftMessageLimit)},
		{"one over", strings.Repeat("x", driftMessageLimit+1), strings.Repeat("x", driftMessageLimit) + "…"},
		{"never half a character", strings.Repeat("x", driftMessageLimit-1) + "é", strings.Repeat("x", driftMessageLimit-1) + "…"},
	} {
		var a App

		o := HelmReleaseObject{}
		o.Status.Conditions = kube.Conditions{{Type: driftCondition, Status: "True", Message: tc.message}}

		if applyDrift(&a, o); !a.Drifted || a.DriftMessage != tc.want {
			t.Errorf("%s: %d bytes", tc.name, len(a.DriftMessage))
		}
	}
}

func TestMapSourceEdges(t *testing.T) {
	for _, tc := range []struct{ name, kind, object, url, ready, level string }{
		{"an OCI Helm repository", "HelmRepository", `{"spec":{"type":"oci","url":"oci://r"}}`, "oci://r", "", kube.HealthOK},
		{"suspended", "HelmRepository", `{"spec":{"type":"oci","url":"oci://r","suspend":true}}`, "oci://r", "Unknown", kube.HealthIdle},
		{"with conditions", "HelmRepository", `{"spec":{"type":"oci","url":"oci://r"},"status":{"conditions":[{"type":"Ready","status":"False"}]}}`, "oci://r", "False", kube.HealthCritical},
		{"a plain Helm repository", "HelmRepository", `{"spec":{"url":"https://r"}}`, "https://r", "Unknown", kube.HealthWarning},
		{"another kind", "OCIRepository", `{"spec":{"type":"oci","url":"oci://r"}}`, "oci://r", "Unknown", kube.HealthWarning},
		{"a bucket", "Bucket", `{"spec":{"endpoint":"s3.example.org/","bucketName":"b"}}`, "s3.example.org/b", "Unknown", kube.HealthWarning},
		{"no bucket name", "Bucket", `{"spec":{"endpoint":"s3.example.org"}}`, "", "Unknown", kube.HealthWarning},
		{"a URL wins", "GitRepository", `{"spec":{"url":"https://g","endpoint":"e","bucketName":"b"}}`, "https://g", "Unknown", kube.HealthWarning},
	} {
		o := SourceObject{}
		if err := json.Unmarshal([]byte(tc.object), &o); err != nil {
			t.Fatal(err)
		}

		o.Kind = tc.kind
		if s := mapSource(o); s.URL != tc.url || s.Ready != tc.ready || s.Level != tc.level {
			t.Errorf("%s: %+v", tc.name, s)
		}
	}
}

// A long inventory or history is cut, the namespaces of the whole inventory kept.
func TestListsAreBounded(t *testing.T) {
	var entries, history []string
	for i := range resourcesMax + 1 {
		entries = append(entries, fmt.Sprintf(`{"id":"ns%d_x__ConfigMap"}`, i))
	}

	for i := range historyMax + 1 {
		history = append(history, fmt.Sprintf(`{"version":%d}`, i))
	}

	var k KustomizationObject
	if err := json.Unmarshal([]byte(`{"status":{"inventory":{"entries":[`+strings.Join(entries, ",")+`]}}}`), &k); err != nil {
		t.Fatal(err)
	}

	if a := mapKustomization(k, nil); len(a.Resources) != resourcesMax || len(a.namespaces) != resourcesMax+1 {
		t.Errorf("%d resources, %d namespaces", len(a.Resources), len(a.namespaces))
	}

	var h HelmReleaseObject
	if err := json.Unmarshal([]byte(`{"status":{"history":[`+strings.Join(history, ",")+`]}}`), &h); err != nil {
		t.Fatal(err)
	}

	if a := mapHelmRelease(h, nil); len(a.History) != historyMax || a.History[0].Version != 0 {
		t.Errorf("%d releases", len(a.History))
	}

	if a := mapHelmRelease(HelmReleaseObject{}, nil); a.Revision != "" || len(a.History) != 0 {
		t.Errorf("no release yet: %+v", a)
	}
}

// The artifact is read in the running controller's manager container, whatever stands around it.
func TestArtifactExecPicksTheManager(t *testing.T) {
	const ns = "/api/v1/namespaces/flux-system/"

	art := &Artifact{URL: "http://source-controller.flux-system.svc/x", Path: "gitrepository/a.tgz"}
	service := `{"spec":{"selector":{"app":"source-controller"}}}`

	for _, tc := range []struct {
		name, service, pods string
		exec                error
		stderr              string
		want                string // "pod/container argv" or the error's text
	}{
		{"the manager", service, `{"items":[
		  {"metadata":{"name":"old"},"spec":{"containers":[{"name":"manager"}]},"status":{"phase":"Failed"}},
		  {"metadata":{"name":"none"},"status":{"phase":"Running"}},
		  {"metadata":{"name":"sc"},"spec":{"containers":[{"name":"proxy"},{"name":"manager","args":["--storage-path=/store"]},{"name":"last"}]},"status":{"phase":"Running"}}]}`,
			nil, "", "sc/manager [cat /store/gitrepository/a.tgz]"},
		{"no manager", service, `{"items":[{"metadata":{"name":"sc"},"spec":{"containers":[{"name":"first"},{"name":"second"}]},"status":{"phase":"Running"}}]}`,
			nil, "", "sc/first [cat /data/gitrepository/a.tgz]"},
		{"none running", service, `{"items":[]}`, nil, "", "no source-controller pod is running"},
		{"selects nothing", `{"spec":{}}`, `{"items":[]}`, nil, "", "selects no pods"},
		{"cat fails", service, `{"items":[{"metadata":{"name":"sc"},"spec":{"containers":[{"name":"m"}]},"status":{"phase":"Running"}}]}`,
			errors.New("exit 1"), " no such file \n", "exit 1: no such file;"},
		{"cat fails silently", service, `{"items":[{"metadata":{"name":"sc"},"spec":{"containers":[{"name":"m"}]},"status":{"phase":"Running"}}]}`,
			errors.New("exit 1"), "", "exit 1;"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			api := kubetest.New(t, map[string]string{"GET " + ns + "services/source-controller": tc.service, "GET " + ns + "pods": tc.pods})
			env := Env{Client: api.KubeClient(t), Exec: func(_ context.Context, _ time.Duration, _ int, _, pod, container string, argv []string) ([]byte, []byte, error) {
				return []byte(pod + "/" + container + " " + fmt.Sprint(argv)), []byte(tc.stderr), tc.exec
			}}

			got, err := FetchArtifact(context.Background(), env, art)
			if err != nil {
				if got = []byte(err.Error()); !strings.Contains(string(got), tc.want) {
					t.Errorf("error %v, want %q", err, tc.want)
				}

				return
			}

			if string(got) != tc.want {
				t.Errorf("read %s, want %s", got, tc.want)
			}
		})
	}

	for _, bad := range []*Artifact{nil, {}, {Path: "a b", URL: art.URL}, {Path: "a..b", URL: art.URL}, {Path: "a", URL: "x"}} {
		if _, err := FetchArtifact(context.Background(), Env{}, bad); err == nil {
			t.Errorf("%+v accepted", bad)
		}
	}
}

func TestReadAsksForPodsOnlyWhenTroubled(t *testing.T) {
	read := func(ready string, pods func(context.Context, []string) ([]kube.Pod, error)) Status {
		t.Helper()

		api := kubetest.New(t, map[string]string{
			"GET /apis": `{"groups":[{"name":"kustomize.toolkit.fluxcd.io","preferredVersion":{"version":"v1"}}]}`,
			"GET /apis/kustomize.toolkit.fluxcd.io/v1/kustomizations": `{"items":[{"metadata":{"name":"a","namespace":"flux-system"},"spec":{"targetNamespace":"web"},"status":{"conditions":[{"type":"Ready","status":"` + ready + `"}]}}]}`,
		})

		s, err := Read(context.Background(), Env{Client: api.KubeClient(t), UnhealthyPods: pods})
		if err != nil || len(s.Apps) != 1 || s.HelmError != "" || s.SourcesError != "" {
			t.Fatalf("%+v, %v", s, err)
		}

		return s
	}

	var asked [][]string

	pods := func(_ context.Context, ns []string) ([]kube.Pod, error) {
		asked = append(asked, ns)

		return []kube.Pod{{Namespace: "web", Name: "web-1"}}, nil
	}

	if s := read("True", pods); len(asked) != 0 || len(s.Apps[0].UnhealthyPods) != 0 {
		t.Errorf("a healthy app: asked %v", asked)
	}

	for i, ready := range []string{"False", "Unknown"} { // critical, then warning
		if s := read(ready, pods); len(asked) != i+1 || asked[i][0] != "web" || len(s.Apps[0].UnhealthyPods) != 1 {
			t.Errorf("Ready %s: asked %v, app %+v", ready, asked, s.Apps[0])
		}
	}

	if s := read("False", nil); len(s.Apps[0].UnhealthyPods) != 0 {
		t.Error("pods from nowhere")
	}

	fails := func(context.Context, []string) ([]kube.Pod, error) {
		return []kube.Pod{{Namespace: "web"}}, errors.New("boom")
	}
	if s := read("False", fails); len(s.Apps[0].UnhealthyPods) != 0 {
		t.Error("pods of a read that failed")
	}
}
