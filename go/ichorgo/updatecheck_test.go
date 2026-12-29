package ichorgo

import (
	"errors"
	"strings"
	"testing"
	"time"
)

func TestCompareVersions(t *testing.T) {
	cases := []struct {
		a, b string
		want int
	}{
		{"v1.14.10", "v1.14.9", 1},
		{"v1.14.1", "v1.14.1", 0},
		{"v1.13.4", "v1.14.0", -1},
		{"v1.15.0-alpha.1", "v1.15.0", -1},
		{"v1.15.0-beta.0", "v1.15.0-alpha.2", 1},
		{"1.14.2", "v1.14.2", 0},
		{"v1.15.0-heimdall.10", "v1.15.0-heimdall.9", 1},
		{"v1.15.0-heimdall.3", "v1.15.0-heimdall.4", -1},
		{"v1.15.0-heimdall.2", "v1.15.0-heimdall.2", 0},
		{"v1.15.0-beta.2", "v1.15.0-beta.1", 1},
		{"v1.15.0-rc.0", "v1.15.0-beta.9", 1},
		{"v1.15.0-alpha", "v1.15.0-alpha.1", -1},
		{"v1.15.0-alpha.1", "v1.15.0-alpha.beta", -1},
		{"v1.15.0-heimdall.1", "v1.15.0", -1},
		{"v1.16.0-heimdall.1", "v1.15.0-heimdall.9", 1},
	}

	for _, c := range cases {
		if got := compareVersions(c.a, c.b); got != c.want {
			t.Errorf("compareVersions(%q, %q) = %d, want %d", c.a, c.b, got, c.want)
		}
	}
}

func TestCheckUpdate(t *testing.T) {
	releases := []talosRelease{
		{Version: "v1.15.0-alpha.1", Prerelease: true},
		{Version: "v1.14.10", Date: "2026-09-20T00:00:00Z"},
		{Version: "v1.14.9"},
		{Version: "v1.13.6"},
	}

	got := checkUpdate(releases, "v1.14.9, v1.14.9,,junk,v1.13.4,v1.14.10")
	if got.Latest != "v1.14.10" || !got.Newer || got.Outdated != 3 || got.Oldest != "v1.13.4" {
		t.Fatalf("unexpected result: %+v", got)
	}

	if got.Notes != "https://github.com/siderolabs/talos/releases/tag/v1.14.10" || got.LatestDate == "" {
		t.Fatalf("missing notes or date: %+v", got)
	}

	if upToDate := checkUpdate(releases, "v1.14.10,v1.15.0-alpha.1"); upToDate.Newer || upToDate.Outdated != 0 {
		t.Fatalf("up-to-date nodes reported outdated: %+v", upToDate)
	}

	if got.OS != "Talos" {
		t.Fatalf("os = %q, want Talos", got.OS)
	}

	stable := append([]talosRelease{{Version: "v1.15.0"}}, releases...)
	if fork := checkUpdate(stable, "v1.14.9,v1.15.0-heimdall.3"); fork != (talosUpdate{}) {
		t.Fatalf("Talos release offered to a HeimdallOS node: %+v", fork)
	}

	if none := checkUpdate(nil, "v1.14.1"); none.Newer || none.Latest != "" {
		t.Fatalf("no releases should report nothing: %+v", none)
	}
}

func TestParseReleasesSortsByVersion(t *testing.T) {
	body := []byte(`[
		{"tag_name":"v1.13.11","published_at":"2026-09-30T00:00:00Z"},
		{"tag_name":"v1.14.2","published_at":"2026-09-29T00:00:00Z"},
		{"tag_name":"v1.12.12","published_at":"2026-09-28T00:00:00Z"},
		{"tag_name":"v1.15.0-alpha.1","prerelease":true,"published_at":"2026-09-27T00:00:00Z"},
		{"tag_name":"v1.14.10","published_at":"2026-09-26T00:00:00Z","draft":true}
	]`)

	got, err := parseReleases(body)
	if err != nil {
		t.Fatal(err)
	}

	var versions []string
	for _, r := range got {
		versions = append(versions, r.Version)
	}

	if want := "v1.15.0-alpha.1,v1.14.2,v1.13.11,v1.12.12"; strings.Join(versions, ",") != want {
		t.Fatalf("got %v, want %s", versions, want)
	}
}

// heimdallList is HeimdallOS/heimdall as parseHeimdallReleases leaves it: -heimdall.N are
// releases, the edge build a pre-release.
var heimdallList = []talosRelease{
	{Version: "v1.15.0-heimdall.10", Date: "2026-12-20T00:00:00Z"},
	{Version: "v1.15.0-heimdall.9", Date: "2026-12-18T00:00:00Z"},
	{Version: "v1.15.0-edge.20261230", Prerelease: true},
	{Version: "v1.15.0-heimdall.2"},
}

func TestCheckUpdateHeimdallOS(t *testing.T) {
	cases := []struct {
		name     string
		nodes    string
		want     talosUpdate
		wantNone bool
	}{
		{
			name:  "one release behind",
			nodes: "v1.15.0-heimdall.9,v1.15.0-heimdall.10,v1.15.0-heimdall.9",
			want: talosUpdate{
				Latest: "v1.15.0-heimdall.10", LatestDate: "2026-12-20T00:00:00Z", Newer: true, Outdated: 2,
				Oldest: "v1.15.0-heimdall.9", OS: "HeimdallOS",
				Notes: "https://github.com/HeimdallOS/heimdall/releases/tag/v1.15.0-heimdall.10",
			},
		},
		{
			name:  "up to date: heimdall.10 is newer than heimdall.9",
			nodes: "v1.15.0-heimdall.10",
			want: talosUpdate{
				Latest: "v1.15.0-heimdall.10", LatestDate: "2026-12-20T00:00:00Z", Oldest: "v1.15.0-heimdall.10",
				OS: "HeimdallOS", Notes: "https://github.com/HeimdallOS/heimdall/releases/tag/v1.15.0-heimdall.10",
			},
		},
		{name: "mixed cluster", nodes: "v1.15.0-heimdall.2,v1.14.9", wantNone: true},
	}

	for _, c := range cases {
		got := checkUpdate(heimdallList, c.nodes)
		if c.wantNone {
			c.want = talosUpdate{}
		}

		if got != c.want {
			t.Errorf("%s: got %+v, want %+v", c.name, got, c.want)
		}
	}
}

func TestCheckUpdateNeverOffersEdge(t *testing.T) {
	list := []talosRelease{{Version: "v1.16.0-edge.20270101"}, {Version: "v1.15.0-heimdall.3"}}

	got := checkUpdate(list, "v1.15.0-heimdall.1")
	if got.Latest != "v1.15.0-heimdall.3" || got.Outdated != 1 {
		t.Fatalf("edge build offered or count wrong: %+v", got)
	}
}

func TestClusterOS(t *testing.T) {
	cases := []struct {
		nodes string
		want  string
		ok    bool
	}{
		{"v1.14.1,v1.14.2", "Talos", true},
		{"v1.15.0-heimdall.1, v1.15.0-heimdall.2", "HeimdallOS", true},
		{"", "Talos", true},
		{"junk,v1.15.0-heimdall.1", "HeimdallOS", true},
		{"v1.15.0-heimdall.1,v1.15.0", "", false},
	}

	for _, c := range cases {
		repo, ok := clusterOS(c.nodes)
		if ok != c.ok || repo.name != c.want {
			t.Errorf("clusterOS(%q) = %q, %v; want %q, %v", c.nodes, repo.name, ok, c.want, c.ok)
		}
	}
}

// TalosUpdateCheck reads the list of the nodes' OS from the cache, one entry per repository:
// a HeimdallOS cluster never gets a Talos release, a Talos cluster never a HeimdallOS one.
func TestTalosUpdateCheckCachePerRepository(t *testing.T) {
	releaseCache.Lock()
	saved := releaseCache.repos
	releaseCache.repos = map[string]releaseCacheEntry{
		talosRepo.releasesURL:    {at: time.Now(), releases: []talosRelease{{Version: "v1.15.1"}}},
		heimdallRepo.releasesURL: {at: time.Now(), releases: heimdallList},
	}
	releaseCache.Unlock()

	t.Cleanup(func() {
		releaseCache.Lock()
		releaseCache.repos = saved
		releaseCache.Unlock()
	})

	cases := []struct{ nodes, want string }{
		{"v1.15.0-heimdall.2", `"latest":"v1.15.0-heimdall.10"`},
		{"v1.15.0", `"latest":"v1.15.1"`},
		{"v1.15.0,v1.15.0-heimdall.2", `"latest":""`},
	}

	for _, c := range cases {
		out, err := TalosUpdateCheck(c.nodes)
		if err != nil || !strings.Contains(out, c.want) {
			t.Errorf("TalosUpdateCheck(%q) = %s, %v; want %s", c.nodes, out, err, c.want)
		}
	}
}

func TestCachedReleasesKeepsFailurePerRepository(t *testing.T) {
	releaseCache.Lock()
	saved := releaseCache.repos
	failure := errors.New("offline")
	releaseCache.repos = map[string]releaseCacheEntry{
		heimdallRepo.releasesURL: {failedAt: time.Now(), err: failure},
		talosRepo.releasesURL:    {at: time.Now(), releases: []talosRelease{{Version: "v1.15.1"}}},
	}
	releaseCache.Unlock()

	t.Cleanup(func() {
		releaseCache.Lock()
		releaseCache.repos = saved
		releaseCache.Unlock()
	})

	if _, err := cachedReleases(heimdallRepo); !errors.Is(err, failure) {
		t.Fatalf("recent HeimdallOS failure not kept: %v", err)
	}

	if got, err := cachedReleases(talosRepo); err != nil || len(got) != 1 {
		t.Fatalf("Talos list affected by the HeimdallOS failure: %v, %v", got, err)
	}
}
