package upstream

import (
	"cmp"
	"net/http"
	"net/url"
	"strconv"
	"testing"
	"time"
)

func TestUpstreamPolicy(t *testing.T) {
	cases := []struct {
		name, current string
		tags          []string
		want          Candidate
	}{
		{
			name: "patch, minor and major", current: "v1.19.0",
			tags: []string{"v1.18.9", "v1.19.1", "v1.19.2", "v1.20.0", "v1.20.1", "v2.0.0", "v2.0.0-rc.1", "1.21.0", "latest"},
			want: Candidate{Current: "v1.19.0", Patch: "v1.19.2", Minor: "v1.20.1", Major: "v2.0.0", Shape: "v{core}"},
		},
		{
			name: "suffix must match", current: "1.19.0-alpine",
			tags: []string{"1.19.2", "1.19.1-alpine", "1.20.0-alpine-slim", "1.21.0-alpine3.20", "1.20.0-alpine"},
			want: Candidate{Current: "1.19.0-alpine", Patch: "1.19.1-alpine", Minor: "1.20.0-alpine", Shape: "{core}-alpine"},
		},
		{
			name: "two parts stay two parts", current: "1.19",
			tags: []string{"1.19.5", "1.20", "1.21", "2.0.1"},
			want: Candidate{Current: "1.19", Minor: "1.21", Shape: "{core}"},
		},
		{
			name: "not a version", current: "latest",
			tags: []string{"1.0.0"},
			want: Candidate{Current: "latest", Reason: ReasonNotVersion},
		},
		{name: "branch", current: "main", want: Candidate{Current: "main", Reason: ReasonNotVersion}},
		{name: "commit", current: "sha-abc123", want: Candidate{Current: "sha-abc123", Reason: ReasonNotVersion}},
		{name: "dashed date", current: "2024-10-01", want: Candidate{Current: "2024-10-01", Reason: ReasonNotVersion}},
		{name: "no tag", current: "", want: Candidate{Reason: ReasonNotVersion}},
		{
			name: "dotted date is a version", current: "2024.10.1",
			tags: []string{"2024.10.3", "2024.11.0", "2025.1.0"},
			want: Candidate{Current: "2024.10.1", Patch: "2024.10.3", Minor: "2024.11.0", Major: "2025.1.0", Shape: "{core}"},
		},
		{
			name: "prerelease current", current: "v1.20.0-rc.1",
			tags: []string{"v1.20.0-rc.2", "v1.20.0-beta.1", "v1.19.9"},
			want: Candidate{Current: "v1.20.0-rc.1", Patch: "v1.20.0-rc.2", Prerelease: true, Shape: "v{core}"},
		},
		{
			name: "prerelease current takes the release", current: "v1.20.0-rc.1",
			tags: []string{"v1.20.0-rc.2", "v1.20.0", "v1.20.0-rc.10"},
			want: Candidate{Current: "v1.20.0-rc.1", Patch: "v1.20.0", Prerelease: true, Shape: "v{core}"},
		},
		{
			name: "release current skips prereleases", current: "6.7.0",
			tags: []string{"6.7.1-rc.1", "6.8.0-beta", "6.7.1"},
			want: Candidate{Current: "6.7.0", Patch: "6.7.1", Shape: "{core}"},
		},
		{
			name: "prerelease keeps its suffix", current: "1.2.0-rc.1-alpine",
			tags: []string{"1.2.0-alpine", "1.2.0-rc.2", "1.2.0-rc.2-alpine"},
			want: Candidate{Current: "1.2.0-rc.1-alpine", Patch: "1.2.0-alpine", Prerelease: true, Shape: "{core}-alpine"},
		},
		{
			name: "release prefix", current: "release-1.4.2",
			tags: []string{"release-1.4.3", "v1.5.0", "1.5.0"},
			want: Candidate{Current: "release-1.4.2", Patch: "release-1.4.3", Shape: "release-{core}"},
		},
		{
			name: "revision counter", current: "1.27.0-debian-12-r5",
			tags: []string{"1.27.0-debian-12-r7", "1.27.1-debian-12-r0", "1.28.0-debian-11-r2", "1.27.1"},
			want: Candidate{Current: "1.27.0-debian-12-r5", Patch: "1.27.1-debian-12-r0", Shape: "{core}-debian-12-r{n}"},
		},
		{
			name: "nothing newer", current: "v2.0.0",
			tags: []string{"v1.0.0", "v2.0.0"},
			want: Candidate{Current: "v2.0.0", Shape: "v{core}"},
		},
		{
			name: "major only", current: "1.2.3",
			tags: []string{"2.0.0", "3.1.0"},
			want: Candidate{Current: "1.2.3", Major: "3.1.0", Shape: "{core}"},
		},
		{
			name: "minor repeats no patch", current: "1.2.3",
			tags: []string{"1.3.0"},
			want: Candidate{Current: "1.2.3", Minor: "1.3.0", Shape: "{core}"},
		},
		{
			name: "build metadata", current: "1.2.3+1",
			tags: []string{"1.2.4+7"},
			want: Candidate{Current: "1.2.3+1", Patch: "1.2.4+7", Shape: "{core}"},
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			if got := classify(tc.current, tc.tags); got != tc.want {
				t.Errorf("classify(%q)\n got %+v\nwant %+v", tc.current, got, tc.want)
			}
		})
	}
}

func TestUpstreamParseVersion(t *testing.T) {
	cases := []struct {
		tag, prefix, pre, suffix string
		parts, revision          int
	}{
		{tag: "v1.20.0-rc.1", prefix: "v", pre: "rc.1", parts: 3, revision: -1},
		{tag: "1.27.0-alpine3.20", suffix: "-alpine3.20", parts: 3, revision: -1},
		{tag: "16.4-bookworm", suffix: "-bookworm", parts: 2, revision: -1},
		{tag: "3.12.1-rootless", suffix: "-rootless", parts: 3, revision: -1},
		{tag: "1.2.3-beta2", pre: "beta2", parts: 3, revision: -1},
		{tag: "1.2.3-prerelease", suffix: "-prerelease", parts: 3, revision: -1},
		{tag: "1.2.3.4", parts: 4, revision: -1},
		{tag: "1.2.3-2", parts: 3, revision: 2},
	}

	for _, tc := range cases {
		v, ok := parseVersion(tc.tag)
		if !ok || v.prefix != tc.prefix || v.pre != tc.pre || v.suffix != tc.suffix || len(v.core) != tc.parts || v.revision != tc.revision {
			t.Errorf("parseVersion(%q) = %+v, %v", tc.tag, v, ok)
		}
	}
}

// Each tag is older than the next, both ways round.
func TestUpstreamVersionOrder(t *testing.T) {
	orders := [][]string{
		{"1.0.0-alpha", "1.0.0-alpha.1", "1.0.0-alpha.2", "1.0.0-beta", "1.0.0-beta2", "1.0.0-rc.9", "1.0.0-rc.10", "1.0.0", "1.0.1-rc.1", "1.0.1"},
		{"1.0.0-rc9", "1.0.0-rc10"},
		{"1.0.0-rc.1.2", "1.0.0-rc.1.10", "1.0.0-rc.2"},
		{"1.27.0-debian-12-r0", "1.27.0-debian-12-r9", "1.27.0-debian-12-r10", "1.27.1-debian-12-r0"},
		{"1.9", "1.10", "2.0"},
	}

	for _, tags := range orders {
		for i := range tags {
			for j := range tags {
				a, okA := parseVersion(tags[i])
				b, okB := parseVersion(tags[j])

				if !okA || !okB {
					t.Fatalf("%s or %s is not a version", tags[i], tags[j])
				}

				if got := cmp.Compare(a.compare(b), 0); got != cmp.Compare(i, j) {
					t.Errorf("%s against %s: %d, want %d", tags[i], tags[j], got, cmp.Compare(i, j))
				}
			}
		}
	}
}

func TestUpstreamVersionLimits(t *testing.T) {
	for tag, want := range map[string]bool{"1.123456789": true, "1.1234567890": false, "1.2.3.4": true, "1": false} {
		if _, ok := parseVersion(tag); ok != want {
			t.Errorf("%s: a version %v, want %v", tag, ok, want)
		}
	}

	for tag, want := range map[string]string{"1.2.3-r0": "{core}-r{n}", "1.2.3-0": "{core}-r{n}", "1.2.3": "{core}"} {
		if v, _ := parseVersion(tag); v.shape() != want {
			t.Errorf("%s: shape %s, want %s", tag, v.shape(), want)
		}
	}

	// A first build and no build at all are two shapes.
	if got := classify("1.2.3", []string{"1.2.4-r0"}); got.Patch != "" {
		t.Errorf("a revision for a tag without one: %+v", got)
	}
}

func TestUpstreamRetryAfter(t *testing.T) {
	header := func(kv ...string) http.Header {
		h := http.Header{}
		for i := 0; i < len(kv); i += 2 {
			h.Set(kv[i], kv[i+1])
		}

		return h
	}
	in := func(d time.Duration) time.Time { return time.Now().Add(d) }

	cases := []struct {
		name     string
		h        http.Header
		min, max int
	}{
		{"nothing", header(), 60, 60},
		{"now", header("Retry-After", "0"), 0, 0},
		{"seconds", header("Retry-After", "7", "RateLimit-Reset", "9"), 7, 7},
		{"negative", header("Retry-After", "-1", "RateLimit-Reset", "9"), 9, 9},
		{"a date", header("Retry-After", in(100*time.Second).UTC().Format(http.TimeFormat)), 90, 100},
		{"a past date", header("Retry-After", in(-time.Hour).UTC().Format(http.TimeFormat)), 0, 0},
		{"reset now", header("RateLimit-Reset", "0"), 0, 0},
		{"reset negative", header("RateLimit-Reset", "-5"), 60, 60},
		{"reset at a Unix time", header("X-RateLimit-Reset", strconv.FormatInt(in(100*time.Second).Unix(), 10)), 90, 100},
	}

	for _, c := range cases {
		if got := retryAfter(c.h); got < c.min || got > c.max {
			t.Errorf("%s: %d, want %d to %d", c.name, got, c.min, c.max)
		}
	}
}

// A token or a credential never leaves the registry's own https host.
func TestUpstreamSameHost(t *testing.T) {
	base, err := url.Parse("https://registry.example/v2/a/tags/list")
	if err != nil {
		t.Fatal(err)
	}

	for link, want := range map[string]string{
		"":                               "",
		"/v2/a/tags/list?last=x":         "https://registry.example/v2/a/tags/list?last=x",
		"https://registry.example/next":  "https://registry.example/next",
		"http://registry.example/next":   "",
		"https://elsewhere.example/next": "",
		"https://registry.example:444/n": "",
		"://":                            "",
	} {
		if got := sameHost(base, link); got != want {
			t.Errorf("%q: %q, want %q", link, got, want)
		}
	}
}

func TestUpstreamTokenCache(t *testing.T) {
	c := newTokenCache()
	c.put("r", "old", "Bearer old", -time.Second)
	c.put("r", "a", "Bearer a", time.Minute)

	if h := c.header("r", "a"); h == nil || *h != "Bearer a" {
		t.Errorf("a valid token: %v", h)
	}

	if h := c.header("r", "old"); h != nil {
		t.Errorf("an expired token is used: %s", *h)
	}

	if h := c.header("r", "missing"); h != nil {
		t.Errorf("a token never stored: %s", *h)
	}

	// Full: the expired entries go, the valid ones stay.
	for i := len(c.tokens); i < cacheEntries; i++ {
		c.put("r", strconv.Itoa(i), "Bearer n", time.Minute)
	}

	c.put("r", "last", "Bearer last", time.Minute)

	if _, kept := c.tokens["r/old"]; kept || c.header("r", "a") == nil {
		t.Errorf("a full cache: expired kept %v, valid kept %v", kept, c.header("r", "a") != nil)
	}
}
