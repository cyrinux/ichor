package gitforge

import (
	"context"
	"net/http"
	"slices"
	"strconv"
	"strings"
	"testing"
	"time"
)

// Every request carries the token the forge reads, and says what it sends and wants.
func TestRequestHeaders(t *testing.T) {
	srv := newFakeForge(t, map[string][]forgeAnswer{
		"GET /api/v3/repos/ops/fleet/git/ref/heads/main": okBody(`{"object":{"sha":"base"}}`),
		"POST /api/v3/repos/ops/fleet/git/refs":          {{Status: http.StatusCreated}},
	})
	f := testForge(t, hostJSON(KindGitHub, srv.URL))

	from, err := f.branchFrom(context.Background(), testRepo, "main")
	if err != nil || from != "base" {
		t.Fatalf("branchFrom %q, %v", from, err)
	}

	if err := f.createBranch(context.Background(), testRepo, from, "ichor/x"); err != nil {
		t.Fatal(err)
	}

	calls := srv.seen()
	if len(calls) != 2 {
		t.Fatalf("%d calls", len(calls))
	}

	for i, contentType := range []string{"", "application/json"} {
		h := calls[i].Header
		if h.Get("Authorization") != "Bearer "+testToken || h.Get("PRIVATE-TOKEN") != "" || h.Get("Accept") != "application/json" ||
			h.Get("User-Agent") != "ichor" || h.Get("Content-Type") != contentType {
			t.Errorf("%s: headers %v", calls[i].Request, h)
		}
	}

	if calls[1].Body != `{"ref":"refs/heads/ichor/x","sha":"base"}` {
		t.Errorf("body %s", calls[1].Body)
	}
}

// Without a token nothing is sent in its place, and a 401 is not tried again.
func TestNoTokenSendsNone(t *testing.T) {
	const user = "GET /api/v4/user"

	srv := newFakeForge(t, map[string][]forgeAnswer{user: {{Status: http.StatusUnauthorized}}})

	if _, err := testForge(t, `{"kind":"gitlab","baseURL":"`+srv.URL+`"}`).Check(context.Background()); err == nil {
		t.Error("a 401 was taken for an answer")
	}

	srv.wantRequests(t, user)

	h := srv.seen()[0].Header
	if h.Values("Authorization") != nil || h.Values("PRIVATE-TOKEN") != nil {
		t.Errorf("headers %v", h)
	}
}

// Only GitLab reads PRIVATE-TOKEN: it is tried there after a 401, with the same body, and the
// token is never sent both ways at once.
func TestPrivateTokenRetry(t *testing.T) {
	const create = "POST /api/v4/projects/ops%2Ffleet/repository/branches"

	refused := forgeAnswer{Status: http.StatusUnauthorized}

	srv := newFakeForge(t, map[string][]forgeAnswer{create: {refused, {Status: http.StatusCreated}}})
	if err := testForge(t, hostJSON(KindGitLab, srv.URL)).createBranch(context.Background(), testRepo, "main", "b"); err != nil {
		t.Fatal(err)
	}

	srv.wantRequests(t, create, create)

	calls := srv.seen()
	if calls[0].Header.Get("Authorization") == "" || calls[0].Header.Get("PRIVATE-TOKEN") != "" ||
		calls[1].Header.Get("Authorization") != "" || calls[1].Header.Get("PRIVATE-TOKEN") != testToken {
		t.Errorf("headers %v then %v", calls[0].Header, calls[1].Header)
	}

	if calls[0].Body != `{"branch":"b","ref":"main"}` || calls[1].Body != calls[0].Body {
		t.Errorf("bodies %q then %q", calls[0].Body, calls[1].Body)
	}

	for kind, path := range map[string]string{KindGitHub: "GET /api/v3/user", KindGitea: "GET /api/v1/user"} {
		srv := newFakeForge(t, map[string][]forgeAnswer{path: {refused}})
		if _, err := testForge(t, hostJSON(kind, srv.URL)).Check(context.Background()); StatusCode(err) != http.StatusUnauthorized {
			t.Errorf("%s: %v", kind, err)
		}

		srv.wantRequests(t, path)
	}
}

func TestStatusWording(t *testing.T) {
	soon := strconv.FormatInt(time.Now().Add(time.Hour).Unix(), 10)

	for _, tc := range []struct {
		name   string
		answer forgeAnswer
		want   string // the whole message, or its start when it ends in …
	}{
		{"redirect", forgeAnswer{Status: 300}, "127.0.0.1 answered with a redirect…"},
		{"last redirect code", forgeAnswer{Status: 399}, "127.0.0.1 answered with a redirect…"},
		{"refused", forgeAnswer{Status: 401}, "the token for 127.0.0.1 was refused"},
		{"not found", forgeAnswer{Status: 404}, "not found"},
		{"rate limited", forgeAnswer{Status: 429}, "rate limited by 127.0.0.1"},
		{"rate limited until", forgeAnswer{Status: 429, Header: map[string]string{"RateLimit-Reset": soon}}, "rate limited by 127.0.0.1 until …"},
		{"GitHub's 403", forgeAnswer{Status: 403, Header: map[string]string{"X-RateLimit-Remaining": "0"}}, "rate limited by 127.0.0.1"},
		{"GitLab's 403", forgeAnswer{Status: 403, Header: map[string]string{"RateLimit-Remaining": "0"}}, "rate limited by 127.0.0.1"},
		{"secondary limit", forgeAnswer{Status: 403, Header: map[string]string{"Retry-After": "60"}}, "rate limited by 127.0.0.1 until …"},
		{"a plain 403", forgeAnswer{Status: 403, Header: map[string]string{"X-RateLimit-Remaining": "12"}, Body: `{"message":"no scope"}`}, "127.0.0.1 answered 403 Forbidden: no scope"},
		{"a 500 at the limit", forgeAnswer{Status: 500, Header: map[string]string{"X-RateLimit-Remaining": "0"}}, "127.0.0.1 answered 500 Internal Server Error"},
		{"400", forgeAnswer{Status: 400, Body: `{"message":{"branch":["taken"]}}`}, `127.0.0.1 answered 400 Bad Request: {"branch":["taken"]}`},
		{"not JSON", forgeAnswer{Status: 502, Body: `<html>`}, "127.0.0.1 answered 502 Bad Gateway"},
		{"no message", forgeAnswer{Status: 502, Body: `{"error":"x"}`}, "127.0.0.1 answered 502 Bad Gateway"},
		{"the token in it", forgeAnswer{Status: 422, Body: `{"message":"bad ` + testToken + `"}`}, "127.0.0.1 answered 422 Unprocessable Entity: bad \u2026"},
	} {
		t.Run(tc.name, func(t *testing.T) {
			srv := newFakeForge(t, map[string][]forgeAnswer{"GET /api/v3/user": {tc.answer}})

			_, err := testForge(t, hostJSON(KindGitHub, srv.URL)).Check(context.Background())
			if err == nil {
				t.Fatal("no error")
			}

			got := err.Error()
			if start, ok := strings.CutSuffix(tc.want, "…"); ok && !strings.HasSuffix(tc.want, "bad …") {
				got, tc.want = got[:min(len(got), len(start))], start
			}

			if got != tc.want {
				t.Errorf("got  %q\nwant %q", err, tc.want)
			}

			if StatusCode(err) != tc.answer.Status {
				t.Errorf("status %d, want %d", StatusCode(err), tc.answer.Status)
			}
		})
	}

	if StatusCode(ErrNotFound) != 0 {
		t.Error("an error with no answer has a status")
	}
}

// The ends of the 2xx range are answers.
func TestStatusSuccessRange(t *testing.T) {
	c := gitForgeClient{host: Host{host: "h"}}
	for code, refused := range map[int]bool{199: true, 200: false, 299: false, 300: true, 400: true} {
		if err := c.status(&http.Response{StatusCode: code, Body: http.NoBody}); (err != nil) != refused {
			t.Errorf("%d: %v", code, err)
		}
	}
}

// A connection that fails names the forge, never the token.
func TestTransportErrorsHideTheToken(t *testing.T) {
	srv := newFakeForge(t, nil)
	srv.Close()

	c := gitForgeClient{host: Host{Kind: KindGitHub, Token: testToken, host: "127.0.0.1"}, api: srv.URL}

	_, err := c.do(context.Background(), http.MethodGet, "/"+testToken, nil)
	if err == nil || !strings.HasPrefix(err.Error(), "127.0.0.1: ") || strings.Contains(err.Error(), testToken) {
		t.Errorf("got %v", err)
	}
}

func TestRateLimitReset(t *testing.T) {
	at := time.Unix(1900000000, 0)

	for _, tc := range []struct {
		name string
		h    map[string]string
		want time.Time
	}{
		{"nothing", nil, time.Time{}},
		{"GitHub", map[string]string{"X-RateLimit-Reset": "1900000000"}, at},
		{"GitLab", map[string]string{"RateLimit-Reset": "1900000000"}, at},
		{"zero", map[string]string{"X-RateLimit-Reset": "0", "Retry-After": "0"}, time.Time{}},
		{"unreadable", map[string]string{"X-RateLimit-Reset": "soon", "Retry-After": "later", "RateLimit-Reset": "1900000000"}, at},
	} {
		h := http.Header{}
		for k, v := range tc.h {
			h.Set(k, v)
		}

		if got := rateLimitReset(h); !got.Equal(tc.want) {
			t.Errorf("%s: %v, want %v", tc.name, got, tc.want)
		}
	}
}

func TestParseHost(t *testing.T) {
	for in, want := range map[string]struct{ kind, base, host string }{
		`{"kind":"demo"}`: {KindDemo, "", "git.home.example"},
		`{"kind":" GitHub ","baseURL":" https://www.github.com/api/v3/ "}`: {KindGitHub, "https://github.com", "github.com"},
		`{"baseURL":"https://git.example.org:8443/forge/api/v1"}`:          {"", "", ""},
		`{"kind":"gitea","baseURL":"https://git.example.org:8443/forge/"}`: {KindGitea, "https://git.example.org:8443/forge", "git.example.org"},
		`{"kind":"gitea","baseURL":"http://localhost:3000"}`:               {KindGitea, "http://localhost:3000", "localhost"},
		`{"kind":"gitea","baseURL":"http://[::1]:3000"}`:                   {KindGitea, "http://[::1]:3000", "::1"},
		`{"kind":"auto","baseURL":"https://codeberg.org"}`:                 {KindGitea, "https://codeberg.org", "codeberg.org"},
		`{"kind":"gitea","baseURL":"http://192.0.2.1"}`:                    {"", "", ""},
		`{"kind":"gitea","baseURL":"ftp://localhost"}`:                     {"", "", ""},
		`{"kind":"svn","baseURL":"https://git.example.org"}`:               {"", "", ""},
		`{"kind":"gitea","baseURL":"https://"}`:                            {"", "", ""},
		`{"kind":"gitea","baseURL":"https://%zz"}`:                         {"", "", ""},
		`{`: {"", "", ""},
	} {
		h, err := ParseHost(in)
		if (want.host == "") != (err != nil) {
			t.Errorf("%s: %v", in, err)

			continue
		}

		if err == nil && (h.Kind != want.kind || want.base != "" && h.BaseURL != want.base || h.HostName() != want.host) {
			t.Errorf("%s: %s %s %s", in, h.Kind, h.BaseURL, h.HostName())
		}
	}
}

// Each forge's API address below its own.
func TestNewAPIAddress(t *testing.T) {
	for base, want := range map[string]string{
		"https://github.com":             "https://api.github.com",
		"https://github.example.org":     "https://github.example.org/api/v3",
		"https://gitlab.example.org/git": "https://gitlab.example.org/git/api/v4",
		"https://gitea.example.org":      "https://gitea.example.org/api/v1",
	} {
		kind := KindAuto
		if strings.Contains(base, "github.example") {
			kind = KindGitHub
		}

		c, err := gitForgeClientOf(testForge(t, hostJSON(kind, base)))
		if err != nil || c.api != want {
			t.Errorf("%s: %s, %v, want %s", base, c.api, err, want)
		}
	}
}

func TestArgs(t *testing.T) {
	const host = `{"kind":"gitea","baseURL":"https://git.example.org","aliases":["ssh.example.org:2222"]}`

	h, repo, ref, path, err := Args(host, "ssh://git@ssh.example.org:2222/ops/fleet.git", " main ", " /apps/web/ ")
	if err != nil || h.HostName() != "git.example.org" || repo != (RepoRef{"git.example.org", "ops", "fleet"}) || ref != "main" || path != "apps/web" {
		t.Errorf("%v %v %q %q %v", h, repo, ref, path, err)
	}

	if _, repo, err := RepoArgs(host, "ssh://git@ssh.example.org:2222/ops/fleet.git"); err != nil || repo != (RepoRef{"git.example.org", "ops", "fleet"}) {
		t.Errorf("RepoArgs %v %v", repo, err)
	}

	for _, tc := range []struct{ host, repo, ref, path, want string }{
		{"{", "https://git.example.org/ops/fleet", "main", "", "invalid Git host"},
		{host, "/srv/git", "main", "", "not a Git repository address"},
		{host, "https://evil.example.org/ops/fleet", "main", "", "not on the Git host git.example.org"},
		// Another port of the alias is another server.
		{host, "ssh://git@ssh.example.org:22/ops/fleet", "main", "", "not on the Git host git.example.org"},
		{host, "https://git.example.org/ops/fleet", " ", "", "no branch, tag or commit"},
		{host, "https://git.example.org/ops/fleet", "main", "a/../../b", "leaves the repository"},
	} {
		if _, _, _, _, err := Args(tc.host, tc.repo, tc.ref, tc.path); err == nil || !strings.Contains(err.Error(), tc.want) {
			t.Errorf("Args(%q, %q, %q): %v, want %q", tc.repo, tc.ref, tc.path, err, tc.want)
		}
	}

	if h, repo, _, _, err := Args(`{"kind":"demo"}`, "", "main", ""); err != nil || h.Kind != KindDemo || repo.Full() != "example-org/platform" {
		t.Errorf("demo %v %v %v", h, repo, err)
	}

	if _, repo, err := RepoArgs(`{"kind":"demo"}`, ""); err != nil || repo.Full() != "example-org/cluster-config" {
		t.Errorf("demo repository %v %v", repo, err)
	}

	for _, bad := range [][2]string{{"{", ""}, {host, "/srv/git"}, {host, "https://evil.example.org/ops/fleet"}} {
		if _, _, err := RepoArgs(bad[0], bad[1]); err == nil {
			t.Errorf("RepoArgs(%q) accepted", bad)
		}
	}
}

func TestSortEntries(t *testing.T) {
	e := []Entry{{Path: "b", Type: "file"}, {Path: "z", Type: "dir"}, {Path: "a", Type: "file"}, {Path: "c", Type: "dir"}}
	SortEntries(e)

	var got []string
	for _, x := range e {
		got = append(got, x.Path)
	}

	if !slices.Equal(got, []string{"c", "z", "a", "b"}) {
		t.Errorf("order %v", got)
	}
}
