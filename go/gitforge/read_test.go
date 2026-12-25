package gitforge

import (
	"context"
	"encoding/base64"
	"errors"
	"fmt"
	"net/http"
	"slices"
	"strings"
	"testing"
)

func TestCheckScopes(t *testing.T) {
	const gitlabUser, gitlabSelf = "GET /api/v4/user", "GET /api/v4/personal_access_tokens/self"

	for _, tc := range []struct {
		name, kind string
		answers    map[string][]forgeAnswer
		missing    []string
	}{
		{"GitHub classic", KindGitHub, map[string][]forgeAnswer{"GET /api/v3/user": {{Header: map[string]string{"X-OAuth-Scopes": "gist, repo"}, Body: `{"login":"me"}`}}}, nil},
		{"GitHub without repo", KindGitHub, map[string][]forgeAnswer{"GET /api/v3/user": {{Header: map[string]string{"X-OAuth-Scopes": "gist, public_repo"}, Body: `{"login":"me"}`}}}, []string{"repo"}},
		{"GitHub fine-grained", KindGitHub, map[string][]forgeAnswer{"GET /api/v3/user": okBody(`{"login":"me"}`)}, nil},
		{"Gitea", KindGitea, map[string][]forgeAnswer{"GET /api/v1/user": okBody(`{"login":"me"}`)}, nil},
		{"GitLab api", KindGitLab, map[string][]forgeAnswer{gitlabUser: okBody(`{"username":"me"}`), gitlabSelf: okBody(`{"scopes":["api"]}`)}, nil},
		{"GitLab read_api", KindGitLab, map[string][]forgeAnswer{gitlabUser: okBody(`{"username":"me"}`), gitlabSelf: okBody(`{"scopes":["read_user","read_api"]}`)}, nil},
		{"GitLab neither", KindGitLab, map[string][]forgeAnswer{gitlabUser: okBody(`{"username":"me"}`), gitlabSelf: okBody(`{"scopes":["read_user"]}`)}, []string{"read_api"}},
		{"GitLab told no scopes", KindGitLab, map[string][]forgeAnswer{gitlabUser: okBody(`{"username":"me"}`), gitlabSelf: okBody(`{"scopes":[]}`)}, nil},
		{"an older GitLab", KindGitLab, map[string][]forgeAnswer{gitlabUser: okBody(`{"username":"me"}`)}, nil},
	} {
		srv := newFakeForge(t, tc.answers)

		got, err := testForge(t, hostJSON(tc.kind, srv.URL)).Check(context.Background())
		if err != nil || got.Login != "me" || got.ScopesOK != (tc.missing == nil) || !slices.Equal(got.Missing, tc.missing) {
			t.Errorf("%s: %+v, %v", tc.name, got, err)
		}
	}
}

func TestContentsTree(t *testing.T) {
	const root, sub = "GET /api/v3/repos/ops/fleet/contents?ref=main", "GET /api/v3/repos/ops/fleet/contents/a%20b/c?ref=main"

	srv := newFakeForge(t, map[string][]forgeAnswer{
		root: okBody(`[{"type":"dir","path":"apps"},{"type":"symlink","path":"l"},{"type":"file","path":"f","size":3}]`),
		sub:  okBody(`{"type":"file","path":"a b/c"}`),
	})
	f := testForge(t, hostJSON(KindGitHub, srv.URL))

	got, err := f.Tree(context.Background(), testRepo, "main", "")
	if want := []Entry{{Path: "apps", Type: "dir"}, {Path: "l", Type: "file"}, {Path: "f", Type: "file", Size: 3}}; err != nil || !slices.Equal(got, want) {
		t.Errorf("tree %v, %v", got, err)
	}

	if _, err := f.Tree(context.Background(), testRepo, "main", "a b/c"); err == nil || err.Error() != "a b/c is a file, not a directory" {
		t.Errorf("a file: %v", err)
	}

	if _, err := f.Tree(context.Background(), testRepo, "main", "gone"); !errors.Is(err, ErrNotFound) {
		t.Errorf("missing: %v", err)
	}
}

func TestContentsFile(t *testing.T) {
	b64 := base64.StdEncoding.EncodeToString([]byte("kind: Deployment\n"))
	huge := strings.Repeat("x", MaxBody)

	for _, tc := range []struct {
		name, body, err string
		want            File
	}{
		{"wrapped base64", `{"type":"file","path":"d/f","sha":"s","size":17,"encoding":"base64","content":"` + b64[:8] + `\n` + b64[8:] + `\n"}`, "", File{Path: "d/f", SHA: "s", Size: 17, Content: "kind: Deployment\n"}},
		{"exactly 1 MiB", fmt.Sprintf(`{"type":"file","path":"d/f","sha":"s","size":%d,"encoding":"base64","content":"eA=="}`, MaxFile), "", File{Path: "d/f", SHA: "s", Size: MaxFile, Content: "x"}},
		{"over 1 MiB", fmt.Sprintf(`{"type":"file","path":"d/f","sha":"s","size":%d,"encoding":"base64","content":"eA=="}`, MaxFile+1), "", File{Path: "d/f", SHA: "s", Size: MaxFile + 1, Truncated: true}},
		{"no content sent", `{"type":"file","path":"d/f","sha":"s","size":9,"encoding":"none"}`, "", File{Path: "d/f", SHA: "s", Size: 9, Truncated: true}},
		{"a directory", `[]`, "is a directory, not a file", File{}},
		{"a submodule", `{"type":"submodule"}`, "is a submodule, not a file", File{}},
		{"another encoding", `{"type":"file","encoding":"rot13"}`, "unexpected encoding", File{}},
		{"bad base64", `{"type":"file","encoding":"base64","content":"***"}`, "unreadable content", File{}},
		{"not JSON", `<html>`, "unreadable answer", File{}},
		// Too large an answer: described from its directory.
		{"too large", `{"content":"` + huge + `"}`, "", File{Path: "d/f", SHA: "listed", Size: 5, Truncated: true}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			srv := newFakeForge(t, map[string][]forgeAnswer{
				"GET /api/v1/repos/ops/fleet/contents/d/f?ref=main": okBody(tc.body),
				"GET /api/v1/repos/ops/fleet/contents/d?ref=main":   okBody(`[{"path":"d/e","sha":"no"},{"path":"d/f","sha":"listed","size":5}]`),
			})

			got, err := testForge(t, hostJSON(KindGitea, srv.URL)).File(context.Background(), testRepo, "main", "d/f")
			if tc.err == "" && err != nil || tc.err != "" && (err == nil || !strings.Contains(err.Error(), tc.err)) || got != tc.want {
				t.Errorf("got %.200v, %v, want %+v %q", got, err, tc.want, tc.err)
			}
		})
	}
}

// A file too large at the root is looked up in the root's listing; one not listed is not found.
func TestContentsListedAtTheRoot(t *testing.T) {
	huge := okBody(`{"content":"` + strings.Repeat("x", MaxBody) + `"}`)
	srv := newFakeForge(t, map[string][]forgeAnswer{
		"GET /api/v1/repos/ops/fleet/contents/f?ref=main": huge,
		"GET /api/v1/repos/ops/fleet/contents/g?ref=main": huge,
		"GET /api/v1/repos/ops/fleet/contents?ref=main":   okBody(`[{"path":"f","sha":"s","size":4}]`),
	})
	f := testForge(t, hostJSON(KindGitea, srv.URL))

	if got, err := f.File(context.Background(), testRepo, "main", "f"); err != nil || got != (File{Path: "f", SHA: "s", Size: 4, Truncated: true}) {
		t.Errorf("got %+v, %v", got, err)
	}

	if _, err := f.File(context.Background(), testRepo, "main", "g"); !errors.Is(err, ErrNotFound) {
		t.Errorf("not listed: %v", err)
	}
}

func TestGitLabTreePages(t *testing.T) {
	page := func(n int, dir string) string {
		path := ""
		if dir != "" {
			path = "path=" + dir + "&"
		}

		return fmt.Sprintf("GET /api/v4/projects/ops%%2Ffleet/repository/tree?page=%d&%sper_page=100&ref=main", n, path)
	}
	next := func(n, body string) []forgeAnswer {
		return []forgeAnswer{{Header: map[string]string{"X-Next-Page": n}, Body: body}}
	}

	srv := newFakeForge(t, map[string][]forgeAnswer{
		page(1, ""):       next("2", `[{"path":"apps","type":"tree"}]`),
		page(2, ""):       next("", `[{"path":"f","type":"blob"}]`),
		page(1, "looped"): next("1", `[{"path":"looped/x","type":"blob"}]`),
		page(1, "gone"):   next("", `[]`),
		page(1, "ends"):   next("2", `[{"path":"ends/x","type":"blob"}]`),
		page(2, "ends"):   next("", `[]`),
	})
	f := testForge(t, hostJSON(KindGitLab, srv.URL))

	got, err := f.Tree(context.Background(), testRepo, "main", "")
	if err != nil || !slices.Equal(got, []Entry{{Path: "apps", Type: "dir"}, {Path: "f", Type: "file"}}) {
		t.Errorf("tree %v, %v", got, err)
	}

	// A page that names itself as the next one ends the listing.
	if got, err := f.Tree(context.Background(), testRepo, "main", "looped"); err != nil || len(got) != 1 {
		t.Errorf("looped %v, %v", got, err)
	}

	// GitLab says an empty list for a directory that is not there; an empty last page is no such thing.
	if _, err := f.Tree(context.Background(), testRepo, "main", "gone"); !errors.Is(err, ErrNotFound) {
		t.Errorf("gone: %v", err)
	}

	if got, err := f.Tree(context.Background(), testRepo, "main", "ends"); err != nil || len(got) != 1 {
		t.Errorf("an empty last page: %v, %v", got, err)
	}

	srv.wantRequests(t, page(1, ""), page(2, ""), page(1, "looped"), page(1, "gone"), page(1, "ends"), page(2, "ends"))

	// An empty repository's root is empty, not missing.
	empty := newFakeForge(t, map[string][]forgeAnswer{page(1, ""): next("", `[]`)})
	if got, err := testForge(t, hostJSON(KindGitLab, empty.URL)).Tree(context.Background(), testRepo, "main", ""); err != nil || len(got) != 0 {
		t.Errorf("empty root %v, %v", got, err)
	}
}

// A listing that never ends stops at gitForgeMaxPages.
func TestGitLabTreeIsBounded(t *testing.T) {
	answers := map[string][]forgeAnswer{}
	for i := 1; i <= gitForgeMaxPages+5; i++ {
		answers[fmt.Sprintf("GET /api/v4/projects/ops%%2Ffleet/repository/tree?page=%d&per_page=100&ref=main", i)] = []forgeAnswer{{Header: map[string]string{"X-Next-Page": fmt.Sprint(i + 1)}, Body: `[{"path":"f","type":"blob"}]`}}
	}

	srv := newFakeForge(t, answers)

	got, err := testForge(t, hostJSON(KindGitLab, srv.URL)).Tree(context.Background(), testRepo, "main", "")
	if err != nil || len(got) != gitForgeMaxPages || len(srv.seen()) != gitForgeMaxPages {
		t.Errorf("%d entries, %d requests, %v", len(got), len(srv.seen()), err)
	}
}

func TestGitLabFile(t *testing.T) {
	const path = " /api/v4/projects/ops%2Ffleet/repository/files/d%2Ff?ref=main"

	size := func(n int) map[string]string {
		return map[string]string{"X-Gitlab-Size": fmt.Sprint(n), "X-Gitlab-Last-Commit-Id": "head"}
	}
	file := func(size int, encoding, content string) string {
		return fmt.Sprintf(`{"file_path":"d/f","size":%d,"encoding":%q,"content":%q,"last_commit_id":"c","blob_id":"b"}`, size, encoding, content)
	}

	for _, tc := range []struct {
		name  string
		head  map[string]string
		body  string
		err   string
		want  File
		calls int
	}{
		{"small", size(1), file(1, "base64", "eA==\n"), "", File{Path: "d/f", SHA: "c", Size: 1, Content: "x"}, 2},
		{"exactly 1 MiB", size(MaxFile), file(MaxFile, "base64", "eA=="), "", File{Path: "d/f", SHA: "c", Size: MaxFile, Content: "x"}, 2},
		{"over: never downloaded", size(MaxFile + 1), "", "", File{Path: "d/f", SHA: "head", Size: MaxFile + 1, Truncated: true}, 1},
		{"over, HEAD does not tell", nil, file(MaxFile+1, "base64", "eA=="), "", File{Path: "d/f", SHA: "c", Size: MaxFile + 1, Truncated: true}, 2},
		{"another encoding", nil, file(1, "text", "x"), "unexpected encoding", File{}, 2},
		{"bad base64", nil, file(1, "base64", "***"), "unreadable content", File{}, 2},
	} {
		t.Run(tc.name, func(t *testing.T) {
			srv := newFakeForge(t, map[string][]forgeAnswer{"HEAD" + path: {{Header: tc.head}}, "GET" + path: okBody(tc.body)})

			got, err := testForge(t, hostJSON(KindGitLab, srv.URL)).File(context.Background(), testRepo, "main", "d/f")
			if tc.err == "" && err != nil || tc.err != "" && (err == nil || !strings.Contains(err.Error(), tc.err)) || got != tc.want || len(srv.seen()) != tc.calls {
				t.Errorf("got %+v, %v after %v", got, err, srv.requests())
			}
		})
	}

	if _, err := testForge(t, hostJSON(KindGitLab, newFakeForge(t, nil).URL)).File(context.Background(), testRepo, "main", "d/f"); !errors.Is(err, ErrNotFound) {
		t.Errorf("missing: %v", err)
	}
}

func TestReadRepo(t *testing.T) {
	gitlab := func(visibility, permissions string) string {
		return `{"default_branch":"main","web_url":"w","visibility":"` + visibility + `","permissions":` + permissions + `}`
	}

	for _, tc := range []struct {
		name, kind, repo, branches, body, branch, head string
		want                                           RepoInfo
	}{
		{"GitHub", KindGitHub, "/api/v3/repos/ops/fleet", "/branches/main", `{"default_branch":"main","html_url":"w","private":true,"permissions":{"push":true}}`, "", `{"commit":{"sha":"h"}}`,
			RepoInfo{DefaultBranch: "main", Branch: "main", HeadSha: "h", WebURL: "w", Private: true, CanPush: true}},
		{"Gitea, a branch asked", KindGitea, "/api/v1/repos/ops/fleet", "/branches/feat/x", `{"default_branch":"main","html_url":"w"}`, "feat/x", `{"commit":{"id":"h"}}`,
			RepoInfo{DefaultBranch: "main", Branch: "feat/x", HeadSha: "h", WebURL: "w"}},
		{"GitLab developer", KindGitLab, "/api/v4/projects/ops%2Ffleet", "/repository/branches/main", gitlab("internal", `{"project_access":{"access_level":30},"group_access":null}`), "", `{"commit":{"id":"h"}}`,
			RepoInfo{DefaultBranch: "main", Branch: "main", HeadSha: "h", WebURL: "w", Private: true, CanPush: true}},
		{"GitLab by its group", KindGitLab, "/api/v4/projects/ops%2Ffleet", "/repository/branches/main", gitlab("public", `{"project_access":{"access_level":10},"group_access":{"access_level":40}}`), "", `{"commit":{"id":"h"}}`,
			RepoInfo{DefaultBranch: "main", Branch: "main", HeadSha: "h", WebURL: "w", CanPush: true}},
		{"GitLab reporter", KindGitLab, "/api/v4/projects/ops%2Ffleet", "/repository/branches/a%2Fb", gitlab("private", `{"project_access":{"access_level":20}}`), "a/b", `{"commit":{"id":"h"}}`,
			RepoInfo{DefaultBranch: "main", Branch: "a/b", HeadSha: "h", WebURL: "w", Private: true}},
	} {
		srv := newFakeForge(t, map[string][]forgeAnswer{"GET " + tc.repo: okBody(tc.body), "GET " + tc.repo + tc.branches: okBody(tc.head)})

		got, err := ReadRepo(context.Background(), testForge(t, hostJSON(tc.kind, srv.URL)), testRepo, tc.branch)
		if err != nil || got != tc.want {
			t.Errorf("%s: %+v, %v", tc.name, got, err)
		}
	}
}

func TestReadRepoErrors(t *testing.T) {
	const repo = "GET /api/v3/repos/ops/fleet"

	read := func(answers map[string][]forgeAnswer) (RepoInfo, error) {
		return ReadRepo(context.Background(), testForge(t, hostJSON(KindGitHub, newFakeForge(t, answers).URL)), testRepo, "")
	}

	if _, err := read(nil); !errors.Is(err, ErrNotFound) {
		t.Errorf("no repository: %v", err)
	}

	if _, err := read(map[string][]forgeAnswer{repo: okBody(`{}`)}); err == nil || err.Error() != "ops/fleet has no branch yet" {
		t.Errorf("no branch: %v", err)
	}

	// The branch is named once the repository was read, so that the caller can word which is missing.
	if info, err := read(map[string][]forgeAnswer{repo: okBody(`{"default_branch":"main"}`)}); !errors.Is(err, ErrNotFound) || info.Branch != "main" {
		t.Errorf("no head: %+v, %v", info, err)
	}
}

func TestRepoError(t *testing.T) {
	other := errors.New("boom")
	if err := RepoError(other, Host{}, testRepo, ""); err != other {
		t.Errorf("another error: %v", err)
	}

	for _, tc := range []struct{ kind, branch, want string }{
		{KindGitHub, "dev", "branch dev is not in ops/fleet"},
		{KindGitHub, "", "ops/fleet: not found or no access with this token (a fine-grained token must have this repository selected)"},
		{KindGitLab, "", "ops/fleet: not found or no access with this token"},
	} {
		if err := RepoError(ErrNotFound, Host{Kind: tc.kind}, testRepo, tc.branch); err.Error() != tc.want {
			t.Errorf("%+v: %v", tc, err)
		}
	}
}

func TestReadErrorsPassThrough(t *testing.T) {
	srv := newFakeForge(t, nil)

	for _, kind := range []string{KindGitHub, KindGitLab, KindGitea} {
		f := testForge(t, hostJSON(kind, srv.URL))
		ctx := context.Background()

		_, check := f.Check(ctx)
		_, tree := f.Tree(ctx, testRepo, "main", "")
		_, info := f.repoInfo(ctx, testRepo)
		_, head := f.branchHead(ctx, testRepo, "main")
		_, commit := f.RefCommit(ctx, testRepo, "main")
		_, request := f.Request(ctx, testRepo, 1)
		_, opened := f.openRequest(ctx, testRepo, Proposal{})
		_, file := f.commitFile(ctx, testRepo, Proposal{Path: "f"})
		_, files := f.commitFiles(ctx, testRepo, Proposal{Files: []ProposalFile{{Path: "f"}}})

		for i, err := range []error{check, tree, info, head, commit, request, opened, file, files, f.createBranch(ctx, testRepo, "a", "b"), f.deleteBranch(ctx, testRepo, "b")} {
			if StatusCode(err) != http.StatusNotFound {
				t.Errorf("%s call %d: %v", kind, i, err)
			}
		}
	}
}
