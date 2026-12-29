package ichorgo

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"sort"
	"time"

	"github.com/cyrinux/ichor/go/internal/httpx"
)

const (
	releasesTimeout = 10 * time.Second
	maxReleases     = 20
)

// osRepo is where an operating system publishes its releases: Talos, or its fork HeimdallOS.
type osRepo struct {
	name        string // "Talos" or "HeimdallOS", as the apps show it
	releasesURL string
	notesURL    string // + version: the release notes
	heimdall    bool
}

var (
	talosRepo = osRepo{
		name:        "Talos",
		releasesURL: "https://api.github.com/repos/siderolabs/talos/releases?per_page=25",
		notesURL:    "https://github.com/siderolabs/talos/releases/tag/",
	}
	heimdallRepo = osRepo{
		name:        "HeimdallOS",
		releasesURL: "https://api.github.com/repos/HeimdallOS/heimdall/releases?per_page=25",
		notesURL:    "https://github.com/HeimdallOS/heimdall/releases/tag/",
		heimdall:    true,
	}
)

// osRepoFor returns the repository of the OS that publishes version (Talos for anything that
// is not a HeimdallOS version, "" included).
func osRepoFor(version string) osRepo {
	if v, ok := normalizeTalosVersion(version); ok && isHeimdallVersion(v) {
		return heimdallRepo
	}

	return talosRepo
}

type talosRelease struct {
	Version    string `json:"version"`
	Date       string `json:"date"` // RFC 3339
	Prerelease bool   `json:"prerelease"`
}

type githubRelease struct {
	TagName     string    `json:"tag_name"`
	Draft       bool      `json:"draft"`
	Prerelease  bool      `json:"prerelease"`
	PublishedAt time.Time `json:"published_at"`
}

// TalosReleases lists the latest Talos releases from GitHub: OSReleases for a Talos node.
func TalosReleases() (out string, err error) {
	defer maskResult(&out, &err)

	return OSReleases("")
}

// OSReleases lists the latest releases of the OS that publishes nodeVersion from GitHub (no
// authentication, 10 s timeout), newest first, at most 20: [{"version","date","prerelease"}].
// A HeimdallOS version (vX.Y.Z-heimdall.N) reads HeimdallOS/heimdall, anything else ("" too)
// the Talos releases. They are suggestions for UpgradeImage; any version can be typed.
func OSReleases(nodeVersion string) (out string, err error) {
	defer maskResult(&out, &err)

	releases, err := fetchReleases(osRepoFor(nodeVersion))
	if err != nil {
		return "", err
	}

	return toJSON(releases)
}

// fetchReleases downloads and parses the release list of repo from GitHub.
func fetchReleases(repo osRepo) ([]talosRelease, error) {
	ctx, cancel := context.WithTimeout(context.Background(), releasesTimeout)
	defer cancel()

	req, err := http.NewRequestWithContext(ctx, http.MethodGet, repo.releasesURL, nil)
	if err != nil {
		return nil, err
	}

	req.Header.Set("Accept", "application/vnd.github+json")

	resp, err := httpx.New(httpx.Opts{FollowRedirects: true}).Do(req)
	if err != nil {
		return nil, fmt.Errorf("fetch %s releases: %s", repo.name, friendlyError(err))
	}

	defer resp.Body.Close() //nolint:errcheck

	if resp.StatusCode != http.StatusOK {
		return nil, fmt.Errorf("fetch %s releases: GitHub answered %s", repo.name, resp.Status)
	}

	body, err := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
	if err != nil {
		return nil, fmt.Errorf("fetch %s releases: %w", repo.name, err)
	}

	if repo.heimdall {
		return parseHeimdallReleases(body)
	}

	return parseReleases(body)
}

// parseHeimdallReleases is parseReleases for HeimdallOS/heimdall: vX.Y.Z-heimdall.N is a
// release whatever GitHub's flag says (HeimdallOS flags every release pre-release), any
// other tag (-edge.20261215, -dev.8, a plain vX.Y.Z) is a pre-release.
func parseHeimdallReleases(body []byte) ([]talosRelease, error) {
	releases, err := parseReleases(body)
	if err != nil {
		return nil, err
	}

	out := make([]talosRelease, 0, len(releases))
	for _, r := range releases {
		out = append(out, talosRelease{Version: r.Version, Date: r.Date, Prerelease: !isHeimdallVersion(r.Version)})
	}

	return out, nil
}

func parseReleases(body []byte) ([]talosRelease, error) {
	var in []githubRelease
	if err := json.Unmarshal(body, &in); err != nil {
		return nil, fmt.Errorf("parse releases: %w", err)
	}

	sort.SliceStable(in, func(i, j int) bool { return in[i].PublishedAt.After(in[j].PublishedAt) })

	out := []talosRelease{}

	for _, r := range in {
		v, ok := normalizeTalosVersion(r.TagName)
		if r.Draft || !ok {
			continue
		}

		out = append(out, talosRelease{Version: v, Date: r.PublishedAt.UTC().Format(time.RFC3339), Prerelease: r.Prerelease})

	}

	// Newest version first, not newest release: patch releases of older lines are published
	// after newer minor versions.
	sort.SliceStable(out, func(i, j int) bool { return compareVersions(out[i].Version, out[j].Version) > 0 })

	if len(out) > maxReleases {
		out = out[:maxReleases]
	}

	return out, nil
}
