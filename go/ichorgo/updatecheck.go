package ichorgo

import (
	"cmp"
	"slices"
	"strconv"
	"strings"
	"sync"
	"time"
)

const updateCheckTTL = 6 * time.Hour

type talosUpdate struct {
	Latest     string `json:"latest"`
	LatestDate string `json:"latestDate"`
	Newer      bool   `json:"newer"`
	Outdated   int    `json:"outdated"` // nodes below latest
	Oldest     string `json:"oldest"`
	Notes      string `json:"notes"`        // release notes URL
	OS         string `json:"os,omitempty"` // "Talos" or "HeimdallOS"; empty with no answer
}

// releaseCacheEntry is the release list of one repository.
type releaseCacheEntry struct {
	at       time.Time
	releases []talosRelease

	// The last failure, kept a while: offline or rate limited (60 requests an hour without
	// a token), every screen asking again would wait for the fetch timeout.
	failedAt time.Time
	err      error
}

// releaseCache holds one entry per repository (its releases URL).
var releaseCache struct {
	sync.Mutex
	repos map[string]releaseCacheEntry
}

const updateCheckRetry = 5 * time.Minute

// TalosUpdateCheck tells whether a newer stable release than the nodes run exists, of the
// OS they run: Talos, or HeimdallOS when every node runs it ("os" says which). nodeVersions
// is comma-separated, one entry per node ("v1.14.1,v1.14.1,v1.13.4"); entries that are empty
// or not versions are skipped. A cluster mixing Talos and HeimdallOS nodes gets an empty
// result: neither release list is an update for all of them. Releases come from GitHub,
// cached for 6 h per repository.
func TalosUpdateCheck(nodeVersions string) (out string, err error) {
	defer maskResult(&out, &err)

	repo, ok := clusterOS(nodeVersions)
	if !ok {
		return toJSON(talosUpdate{})
	}

	releases, err := cachedReleases(repo)
	if err != nil {
		return "", err
	}

	return toJSON(checkUpdate(releases, nodeVersions))
}

// clusterOS returns the repository whose releases are updates for every node; false when
// the nodes mix Talos and HeimdallOS. No valid version means Talos, as before HeimdallOS.
func clusterOS(nodeVersions string) (osRepo, bool) {
	talos, heimdall := false, false

	for _, raw := range strings.Split(nodeVersions, ",") {
		v, ok := normalizeTalosVersion(raw)
		if !ok {
			continue
		}

		if isHeimdallVersion(v) {
			heimdall = true
		} else {
			talos = true
		}
	}

	switch {
	case talos && heimdall:
		return osRepo{}, false
	case heimdall:
		return heimdallRepo, true
	default:
		return talosRepo, true
	}
}

func cachedReleases(repo osRepo) ([]talosRelease, error) {
	releaseCache.Lock()
	defer releaseCache.Unlock()

	e := releaseCache.repos[repo.releasesURL]

	if e.releases != nil && time.Since(e.at) < updateCheckTTL {
		return e.releases, nil
	}

	if e.err != nil && time.Since(e.failedAt) < updateCheckRetry {
		return nil, e.err
	}

	releases, err := fetchReleases(repo)

	next := releaseCacheEntry{at: e.at, releases: e.releases}
	if err != nil {
		next.failedAt, next.err = time.Now(), err
	} else {
		next = releaseCacheEntry{at: time.Now(), releases: releases}
	}

	if releaseCache.repos == nil {
		releaseCache.repos = map[string]releaseCacheEntry{}
	}

	releaseCache.repos[repo.releasesURL] = next

	return releases, err
}

// stableRelease tells whether r is a release (not a pre-release) of repo: vX.Y.Z for Talos,
// vX.Y.Z-heimdall.N for HeimdallOS.
func stableRelease(r talosRelease, repo osRepo) bool {
	if r.Prerelease {
		return false
	}

	if repo.heimdall {
		return isHeimdallVersion(r.Version)
	}

	return prereleaseOf(r.Version) == ""
}

// checkUpdate compares the node versions with the newest stable release of their OS
// (releases is that OS's list); empty when the nodes mix Talos and HeimdallOS.
func checkUpdate(releases []talosRelease, nodeVersions string) talosUpdate {
	repo, ok := clusterOS(nodeVersions)
	if !ok {
		return talosUpdate{}
	}

	var latest *talosRelease

	for i := range releases {
		r := &releases[i]
		if !stableRelease(*r, repo) {
			continue
		}

		if latest == nil || compareVersions(r.Version, latest.Version) > 0 {
			latest = r
		}
	}

	out := talosUpdate{}
	if latest == nil {
		return out
	}

	out.Latest, out.LatestDate, out.OS = latest.Version, latest.Date, repo.name
	out.Notes = repo.notesURL + latest.Version

	for _, raw := range strings.Split(nodeVersions, ",") {
		v, ok := normalizeTalosVersion(raw)
		if !ok {
			continue
		}

		if out.Oldest == "" || compareVersions(v, out.Oldest) < 0 {
			out.Oldest = v
		}

		if compareVersions(v, latest.Version) < 0 {
			out.Outdated++
		}
	}

	out.Newer = out.Outdated > 0

	return out
}

// compareVersions orders "v1.14.10" after "v1.14.9", a prerelease ("v1.15.0-alpha.1")
// before its release, and pre-releases by semver rule 11 ("heimdall.10" after "heimdall.9").
// Returns -1, 0 or 1.
func compareVersions(a, b string) int {
	na, nb := versionNumbers(a), versionNumbers(b)
	if c := slices.Compare(na[:], nb[:]); c != 0 {
		return c
	}

	pa, pb := prereleaseOf(a), prereleaseOf(b)

	switch {
	case pa == pb:
		return 0
	case pa == "":
		return 1
	case pb == "":
		return -1
	default:
		return comparePrerelease(pa, pb)
	}
}

// comparePrerelease compares two pre-release parts identifier by identifier (semver rule
// 11): numbers as numbers, a number before a word, words as text, and a shorter list of
// equal identifiers first.
func comparePrerelease(a, b string) int {
	ia, ib := strings.Split(a, "."), strings.Split(b, ".")

	for i := range min(len(ia), len(ib)) {
		if c := compareIdentifier(ia[i], ib[i]); c != 0 {
			return c
		}
	}

	return cmp.Compare(len(ia), len(ib))
}

func compareIdentifier(a, b string) int {
	na, errA := strconv.ParseUint(a, 10, 64)
	nb, errB := strconv.ParseUint(b, 10, 64)

	switch {
	case errA == nil && errB == nil:
		return cmp.Compare(na, nb)
	case errA == nil:
		return -1
	case errB == nil:
		return 1
	default:
		return strings.Compare(a, b)
	}
}

func versionNumbers(v string) [3]int {
	core, _, _ := strings.Cut(strings.TrimPrefix(strings.TrimSpace(v), "v"), "-")

	var out [3]int

	for i, part := range strings.SplitN(core, ".", 3) {
		n, _ := strconv.Atoi(part)
		out[i] = n
	}

	return out
}

func prereleaseOf(v string) string {
	_, pre, _ := strings.Cut(strings.TrimSpace(v), "-")

	return pre
}
