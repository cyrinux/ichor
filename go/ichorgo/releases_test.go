package ichorgo

import (
	"strings"
	"testing"
)

func TestOSRepoFor(t *testing.T) {
	cases := []struct{ version, want string }{
		{"v1.15.0-heimdall.2", "HeimdallOS"},
		{"1.15.0-heimdall.2", "HeimdallOS"},
		{"v1.15.0", "Talos"},
		{"v1.15.0-alpha.1", "Talos"},
		{"", "Talos"},
		{"heimdall.2", "Talos"},
	}

	for _, c := range cases {
		if got := osRepoFor(c.version).name; got != c.want {
			t.Errorf("osRepoFor(%q) = %q, want %q", c.version, got, c.want)
		}
	}
}

// HeimdallOS flags every release pre-release on GitHub: -heimdall.N are releases anyway, the
// rest of the repository's tags stay pre-releases, newest version first (heimdall.10 first).
func TestParseHeimdallReleases(t *testing.T) {
	body := []byte(`[
		{"tag_name":"v1.15.0-heimdall.9","prerelease":true,"published_at":"2026-12-18T00:00:00Z"},
		{"tag_name":"v1.15.0-edge.20261215","prerelease":true,"published_at":"2026-12-15T00:00:00Z"},
		{"tag_name":"v1.15.0-heimdall.10","prerelease":true,"published_at":"2026-12-20T00:00:00Z"},
		{"tag_name":"v1.15.0-dev.8","prerelease":false,"published_at":"2026-12-10T00:00:00Z"},
		{"tag_name":"v1.15.0-heimdall.11","prerelease":true,"draft":true,"published_at":"2026-12-21T00:00:00Z"}
	]`)

	got, err := parseHeimdallReleases(body)
	if err != nil {
		t.Fatal(err)
	}

	var parts []string

	for _, r := range got {
		kind := "release"
		if r.Prerelease {
			kind = "pre"
		}

		parts = append(parts, r.Version+"="+kind)
	}

	want := "v1.15.0-heimdall.10=release,v1.15.0-heimdall.9=release,v1.15.0-edge.20261215=pre,v1.15.0-dev.8=pre"
	if strings.Join(parts, ",") != want {
		t.Fatalf("got %s\nwant %s", strings.Join(parts, ","), want)
	}

	if _, err := parseHeimdallReleases([]byte("{")); err == nil {
		t.Fatal("bad JSON accepted")
	}
}

// The update notice never offers an edge build, even one GitHub does not flag.
func TestHeimdallEdgeNeverOffered(t *testing.T) {
	body := []byte(`[
		{"tag_name":"v1.16.0-edge.20270101","prerelease":false,"published_at":"2027-01-01T00:00:00Z"},
		{"tag_name":"v1.15.0-heimdall.3","prerelease":true,"published_at":"2026-12-20T00:00:00Z"}
	]`)

	releases, err := parseHeimdallReleases(body)
	if err != nil {
		t.Fatal(err)
	}

	if got := checkUpdate(releases, "v1.15.0-heimdall.2"); got.Latest != "v1.15.0-heimdall.3" || !got.Newer {
		t.Fatalf("got %+v", got)
	}
}
