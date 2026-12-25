package gitforge

import (
	"context"
	"errors"
	"net/http"
	"strconv"
	"strings"
	"testing"
)

const testTarball = "GET /api/v3/repos/ops/fleet/tarball/v1.0"

func archiveOf(t *testing.T, kind, baseURL, ref string) ([]byte, error) {
	t.Helper()

	h, err := ParseHost(hostJSON(kind, baseURL))
	if err != nil {
		t.Fatal(err)
	}

	return Archive(context.Background(), h, testRepo, ref)
}

func TestArchivePaths(t *testing.T) {
	for kind, want := range map[string]string{
		KindGitHub: "GET /api/v3/repos/ops/fleet/tarball/feat/x",
		KindGitLab: "GET /api/v4/projects/ops%2Ffleet/repository/archive.tar.gz?sha=feat%2Fx",
		KindGitea:  "GET /api/v1/repos/ops/fleet/archive/feat/x.tar.gz",
	} {
		srv := newFakeForge(t, map[string][]forgeAnswer{want: okBody("tgz")})

		if got, err := archiveOf(t, kind, srv.URL, "feat/x"); err != nil || string(got) != "tgz" {
			t.Errorf("%s: %q, %v (asked %v)", kind, got, err, srv.requests())
		}
	}
}

func redirectTo(loc string) []forgeAnswer {
	return []forgeAnswer{{Status: http.StatusFound, Header: map[string]string{"Location": loc}}}
}

// GitHub's archive is on another host, behind a signed URL: the token does not go there.
func TestArchiveRedirectLeavesTheTokenBehind(t *testing.T) {
	other := newFakeForge(t, map[string][]forgeAnswer{"GET /signed?sig=1": okBody("tgz")})
	srv := newFakeForge(t, map[string][]forgeAnswer{testTarball: redirectTo(other.URL + "/signed?sig=1")})

	if got, err := archiveOf(t, KindGitHub, srv.URL, "v1.0"); err != nil || string(got) != "tgz" {
		t.Fatalf("%q, %v", got, err)
	}

	if h := srv.seen()[0].Header; h.Get("Authorization") != "Bearer "+testToken {
		t.Errorf("the forge got %v", h)
	}

	h := other.seen()[0].Header
	if h.Values("Authorization") != nil || h.Values("PRIVATE-TOKEN") != nil || h.Get("User-Agent") != "ichor" {
		t.Errorf("the other host got %v", h)
	}
}

// On the forge's own address the token follows, in the header that worked.
func TestArchiveRedirectOnTheForgeKeepsTheToken(t *testing.T) {
	const archive, moved = "GET /api/v4/projects/ops%2Ffleet/repository/archive.tar.gz?sha=v1.0", "GET /moved"

	srv := newFakeForge(t, map[string][]forgeAnswer{
		archive: {{Status: http.StatusUnauthorized}, redirectTo("/moved")[0]},
		moved:   okBody("tgz"),
	})

	if got, err := archiveOf(t, KindGitLab, srv.URL, "v1.0"); err != nil || string(got) != "tgz" {
		t.Fatalf("%q, %v", got, err)
	}

	srv.wantRequests(t, archive, archive, moved)

	for i, private := range []string{"", testToken, testToken} {
		h := srv.seen()[i].Header
		if h.Get("PRIVATE-TOKEN") != private || (h.Get("Authorization") == "") != (private != "") {
			t.Errorf("request %d: %v", i, h)
		}
	}

	srv = newFakeForge(t, map[string][]forgeAnswer{testTarball: redirectTo("/moved"), moved: okBody("tgz")})
	if _, err := archiveOf(t, KindGitHub, srv.URL, "v1.0"); err != nil {
		t.Fatal(err)
	}

	if h := srv.seen()[1].Header; h.Get("Authorization") != "Bearer "+testToken || h.Get("PRIVATE-TOKEN") != "" {
		t.Errorf("followed with %v", h)
	}
}

func TestArchiveErrors(t *testing.T) {
	closed := newFakeForge(t, nil)
	closed.Close()

	length := func(n int) []forgeAnswer {
		return []forgeAnswer{{Header: map[string]string{"Content-Length": strconv.Itoa(n)}}}
	}

	for _, tc := range []struct {
		name    string
		answers []forgeAnswer
		want    string
	}{
		{"nowhere", redirectTo(""), "a redirect to nowhere"},
		{"no host", redirectTo("mailto:x"), "a redirect to nowhere"},
		{"plain http", redirectTo("http://codeload.example.org/x"), "a plain http address"},
		{"another scheme", redirectTo("ftp://127.0.0.1/x"), "a plain http address"},
		// The signed address is a credential: never in an error.
		{"the other host is down", redirectTo(closed.URL + "/signed?sig=secret"), "127.0.0.1: the archive download failed"},
		{"a second redirect", redirectTo("/again"), "answered with a redirect"},
		{"announced too large", length(MaxArchive + 1), ErrArchiveTooLarge.Error()},
		{"missing", nil, ErrNotFound.Error()},
		{"refused", []forgeAnswer{{Status: http.StatusUnauthorized}}, "the token for 127.0.0.1 was refused"},
	} {
		srv := newFakeForge(t, map[string][]forgeAnswer{testTarball: tc.answers, "GET /again": redirectTo("/again")})

		got, err := archiveOf(t, KindGitHub, srv.URL, "v1.0")
		if err == nil || !strings.Contains(err.Error(), tc.want) || strings.Contains(err.Error(), "secret") || got != nil {
			t.Errorf("%s: %d bytes, %v, want %q", tc.name, len(got), err, tc.want)
		}
	}

	if _, err := archiveOf(t, KindGitHub, closed.URL, "v1.0"); err == nil || !strings.HasPrefix(err.Error(), "127.0.0.1: ") {
		t.Errorf("the forge is down: %v", err)
	}
}

// The limit holds for a body whose length was not announced, and is not one byte short.
func TestArchiveLimit(t *testing.T) {
	for size, refused := range map[int]bool{MaxArchive: false, MaxArchive + 1: true} {
		srv := newFakeForge(t, map[string][]forgeAnswer{testTarball: okBody(strings.Repeat("x", size))})

		got, err := archiveOf(t, KindGitHub, srv.URL, "v1.0")
		if errors.Is(err, ErrArchiveTooLarge) != refused || !refused && len(got) != size {
			t.Errorf("%d bytes: %d, %v", size, len(got), err)
		}
	}
}

func TestRefCommit(t *testing.T) {
	const gitea = "GET /api/v1/repos/ops/fleet/commits?files=false&limit=1&sha=v1.0&stat=false&verification=false"

	for _, tc := range []struct{ name, kind, path, body, want string }{
		{"GitHub", KindGitHub, "GET /api/v3/repos/ops/fleet/commits/v1.0", `{"sha":"c"}`, "c"},
		{"GitLab", KindGitLab, "GET /api/v4/projects/ops%2Ffleet/repository/commits/v1.0", `{"id":"c"}`, "c"},
		{"Gitea", KindGitea, gitea, `[{"sha":"c"},{"sha":"d"}]`, "c"},
		{"Gitea, none", KindGitea, gitea, `[]`, ""},
	} {
		srv := newFakeForge(t, map[string][]forgeAnswer{tc.path: okBody(tc.body)})

		got, err := testForge(t, hostJSON(tc.kind, srv.URL)).RefCommit(context.Background(), testRepo, "v1.0")
		if got != tc.want || (tc.want == "") != errors.Is(err, ErrNotFound) {
			t.Errorf("%s: %q, %v", tc.name, got, err)
		}
	}
}
