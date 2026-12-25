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

// proposeStep is a request of a proposal and the body it must carry ("" for none).
type proposeStep struct{ request, body string }

// fixSuffix makes the generated branch suffixes 0001, 0002...
func fixSuffix(t *testing.T) {
	t.Helper()

	n, prev := 0, BranchSuffix
	BranchSuffix = func() string { n++; return fmt.Sprintf("%04d", n) }

	t.Cleanup(func() { BranchSuffix = prev })
}

func wantSteps(t *testing.T, srv *fakeForge, want []proposeStep) {
	t.Helper()

	var got []proposeStep
	for _, c := range srv.seen() {
		got = append(got, proposeStep{c.Request, c.Body})
	}

	if !slices.Equal(got, want) {
		t.Errorf("sent\n%+v\nwant\n%+v", got, want)
	}
}

func b64(s string) string { return base64.StdEncoding.EncodeToString([]byte(s)) }

// The whole of a one-file proposal on each forge: what is sent, in order, and what comes back.
func TestProposeOneFile(t *testing.T) {
	const gh, gl, gt = "/api/v3/repos/ops/fleet", "/api/v4/projects/ops%2Ffleet", "/api/v1/repos/ops/fleet"

	p := Proposal{BaseRef: "main", Path: "a/f.yaml", Content: "x", FileSha: "old", Message: "msg", Title: "Scale it!", Body: "why"}

	for _, tc := range []struct {
		name, kind string
		draft      bool
		create     bool // a new file
		answers    map[string][]forgeAnswer
		steps      []proposeStep
		want       ProposeResult
	}{
		{"GitHub", KindGitHub, true, false, map[string][]forgeAnswer{
			"GET " + gh + "/git/ref/heads/main": okBody(`{"object":{"sha":"base"}}`),
			"POST " + gh + "/git/refs":          {{Status: 201}},
			"PUT " + gh + "/contents/a/f.yaml":  okBody(`{"commit":{"sha":"c1"}}`),
			"POST " + gh + "/pulls":             {{Status: 201, Body: `{"html_url":"u","number":4}`}},
		}, []proposeStep{
			{"GET " + gh + "/git/ref/heads/main", ""},
			{"POST " + gh + "/git/refs", `{"ref":"refs/heads/ichor/scale-it-0001","sha":"base"}`},
			{"PUT " + gh + "/contents/a/f.yaml", `{"branch":"ichor/scale-it-0001","content":"eA==","message":"msg","sha":"old"}`},
			{"POST " + gh + "/pulls", `{"base":"main","body":"why","draft":true,"head":"ichor/scale-it-0001","title":"Scale it!"}`},
		}, ProposeResult{URL: "u", Number: 4, Branch: "ichor/scale-it-0001", Commit: "c1", Commits: []string{"c1"}}},
		{"GitLab, a draft", KindGitLab, true, false, map[string][]forgeAnswer{
			"POST " + gl + "/repository/branches":        {{Status: 201}},
			"PUT " + gl + "/repository/files/a%2Ff.yaml": okBody(`{}`),
			"POST " + gl + "/merge_requests":             {{Status: 201, Body: `{"web_url":"u","iid":5,"sha":"mr"}`}},
		}, []proposeStep{
			{"POST " + gl + "/repository/branches", `{"branch":"ichor/scale-it-0001","ref":"main"}`},
			{"PUT " + gl + "/repository/files/a%2Ff.yaml", `{"branch":"ichor/scale-it-0001","commit_message":"msg","content":"x","last_commit_id":"old"}`},
			{"POST " + gl + "/merge_requests", `{"description":"why","remove_source_branch":true,"source_branch":"ichor/scale-it-0001","target_branch":"main","title":"Draft: Scale it!"}`},
		}, ProposeResult{URL: "u", Number: 5, Branch: "ichor/scale-it-0001", Commit: "mr"}},
		{"GitLab, a new file", KindGitLab, false, true, map[string][]forgeAnswer{
			"POST " + gl + "/repository/branches":         {{Status: 201}},
			"POST " + gl + "/repository/files/a%2Ff.yaml": {{Status: 201}},
			"POST " + gl + "/merge_requests":              {{Status: 201, Body: `{"web_url":"u","iid":5,"sha":"mr"}`}},
		}, []proposeStep{
			{"POST " + gl + "/repository/branches", `{"branch":"ichor/scale-it-0001","ref":"main"}`},
			{"POST " + gl + "/repository/files/a%2Ff.yaml", `{"branch":"ichor/scale-it-0001","commit_message":"msg","content":"x"}`},
			{"POST " + gl + "/merge_requests", `{"description":"why","remove_source_branch":true,"source_branch":"ichor/scale-it-0001","target_branch":"main","title":"Scale it!"}`},
		}, ProposeResult{URL: "u", Number: 5, Branch: "ichor/scale-it-0001", Commit: "mr"}},
		{"Gitea, a draft", KindGitea, true, false, map[string][]forgeAnswer{
			"POST " + gt + "/branches":         {{Status: 201}},
			"PUT " + gt + "/contents/a/f.yaml": okBody(`{"commit":{"sha":"c1"}}`),
			"POST " + gt + "/pulls":            {{Status: 201, Body: `{"html_url":"u","number":6}`}},
		}, []proposeStep{
			{"POST " + gt + "/branches", `{"new_branch_name":"ichor/scale-it-0001","old_branch_name":"main"}`},
			{"PUT " + gt + "/contents/a/f.yaml", `{"branch":"ichor/scale-it-0001","content":"eA==","message":"msg","sha":"old"}`},
			{"POST " + gt + "/pulls", `{"base":"main","body":"why","head":"ichor/scale-it-0001","title":"WIP: Scale it!"}`},
		}, ProposeResult{URL: "u", Number: 6, Branch: "ichor/scale-it-0001", Commit: "c1", Commits: []string{"c1"}}},
		{"Gitea, a new file", KindGitea, false, true, map[string][]forgeAnswer{
			"POST " + gt + "/branches":          {{Status: 201}},
			"POST " + gt + "/contents/a/f.yaml": {{Status: 201, Body: `{"commit":{"sha":"c1"}}`}},
			"POST " + gt + "/pulls":             {{Status: 201, Body: `{"html_url":"u","number":6}`}},
		}, []proposeStep{
			{"POST " + gt + "/branches", `{"new_branch_name":"ichor/scale-it-0001","old_branch_name":"main"}`},
			{"POST " + gt + "/contents/a/f.yaml", `{"branch":"ichor/scale-it-0001","content":"eA==","message":"msg"}`},
			{"POST " + gt + "/pulls", `{"base":"main","body":"why","head":"ichor/scale-it-0001","title":"Scale it!"}`},
		}, ProposeResult{URL: "u", Number: 6, Branch: "ichor/scale-it-0001", Commit: "c1", Commits: []string{"c1"}}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			fixSuffix(t)

			srv := newFakeForge(t, tc.answers)

			p := p
			p.Draft = tc.draft

			if tc.create {
				p.FileSha = ""
			}

			got, err := Propose(context.Background(), testForge(t, hostJSON(tc.kind, srv.URL)), testRepo, p)
			if err != nil || fmt.Sprintf("%+v", got) != fmt.Sprintf("%+v", tc.want) {
				t.Errorf("got %+v, %v, want %+v", got, err, tc.want)
			}

			wantSteps(t, srv, tc.steps)
		})
	}
}

// proposeFiles is an edit, a new file and a deletion.
var proposeFiles = []ProposalFile{{Path: "a b", Content: "1", FileSha: "s1"}, {Path: "new", Content: "2"}, {Path: "old", FileSha: "s3", Delete: true}}

func TestCommitFiles(t *testing.T) {
	const gh, gl, gt = "/api/v3/repos/ops/fleet/contents", "/api/v4/projects/ops%2Ffleet/repository/commits", "/api/v1/repos/ops/fleet/contents"

	p := Proposal{Branch: "b", Message: "m", Files: proposeFiles}
	each := func(base, create string) []proposeStep {
		return []proposeStep{
			{"PUT " + base + "/a%20b", `{"branch":"b","content":"` + b64("1") + `","message":"m (1/3)","sha":"s1"}`},
			{create + " " + base + "/new", `{"branch":"b","content":"` + b64("2") + `","message":"m (2/3)"}`},
			{"DELETE " + base + "/old", `{"branch":"b","message":"m (3/3)","sha":"s3"}`},
		}
	}
	answers := func(steps []proposeStep) map[string][]forgeAnswer {
		out := map[string][]forgeAnswer{}
		for i, s := range steps {
			out[s.request] = okBody(fmt.Sprintf(`{"commit":{"sha":"c%d"}}`, i+1))
		}

		return out
	}
	giteaFiles := proposeStep{"POST " + gt, `{"branch":"b","files":[{"content":"MQ==","operation":"update","path":"a b","sha":"s1"},{"content":"Mg==","operation":"create","path":"new"},{"operation":"delete","path":"old","sha":"s3"}],"message":"m"}`}
	gitlabFiles := proposeStep{"POST " + gl, `{"actions":[{"action":"update","content":"1","file_path":"a b","last_commit_id":"s1"},{"action":"create","content":"2","file_path":"new"},{"action":"delete","file_path":"old","last_commit_id":"s3"}],"branch":"b","commit_message":"m"}`}

	olderGitea := func(status int) map[string][]forgeAnswer {
		out := answers(each(gt, "POST"))
		out[giteaFiles.request] = []forgeAnswer{{Status: status}}

		return out
	}

	for _, tc := range []struct {
		name, kind string
		answers    map[string][]forgeAnswer
		steps      []proposeStep
		want       []string
	}{
		{"GitHub, one commit each", KindGitHub, answers(each(gh, "PUT")), each(gh, "PUT"), []string{"c1", "c2", "c3"}},
		{"GitLab, one commit", KindGitLab, map[string][]forgeAnswer{gitlabFiles.request: okBody(`{"id":"c"}`)}, []proposeStep{gitlabFiles}, []string{"c"}},
		{"GitLab, not told", KindGitLab, map[string][]forgeAnswer{gitlabFiles.request: okBody(`{}`)}, []proposeStep{gitlabFiles}, nil},
		{"Gitea, one commit", KindGitea, map[string][]forgeAnswer{giteaFiles.request: okBody(`{"commit":{"sha":"c"}}`)}, []proposeStep{giteaFiles}, []string{"c"}},
		{"Gitea, not told", KindGitea, map[string][]forgeAnswer{giteaFiles.request: okBody(`{}`)}, []proposeStep{giteaFiles}, nil},
		{"an older Gitea's 404", KindGitea, olderGitea(404), append([]proposeStep{giteaFiles}, each(gt, "POST")...), []string{"c1", "c2", "c3"}},
		{"an older Gitea's 405", KindGitea, olderGitea(405), append([]proposeStep{giteaFiles}, each(gt, "POST")...), []string{"c1", "c2", "c3"}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			srv := newFakeForge(t, tc.answers)

			got, err := commitProposal(context.Background(), testForge(t, hostJSON(tc.kind, srv.URL)), testRepo, p)
			if err != nil || !slices.Equal(got, tc.want) {
				t.Errorf("commits %v, %v", got, err)
			}

			wantSteps(t, srv, tc.steps)
		})
	}

	// Any other refusal of Gitea's is the answer: nothing is written one by one after it.
	srv := newFakeForge(t, map[string][]forgeAnswer{giteaFiles.request: {{Status: 500}}})
	if _, err := commitProposal(context.Background(), testForge(t, hostJSON(KindGitea, srv.URL)), testRepo, p); StatusCode(err) != 500 {
		t.Errorf("a 500: %v", err)
	}

	wantSteps(t, srv, []proposeStep{giteaFiles})

	// A single file keeps its message as typed.
	srv = newFakeForge(t, map[string][]forgeAnswer{"PUT " + gh + "/new": okBody(`{}`)})
	if got, err := commitProposal(context.Background(), testForge(t, hostJSON(KindGitHub, srv.URL)), testRepo, Proposal{Branch: "b", Message: "m", Files: proposeFiles[1:2]}); err != nil || len(got) != 0 {
		t.Errorf("one file: %v, %v", got, err)
	}

	wantSteps(t, srv, []proposeStep{{"PUT " + gh + "/new", `{"branch":"b","content":"Mg==","message":"m"}`}})
}

// scriptedForge fails where told and keeps what was done.
type scriptedForge struct {
	fail   map[string][]error // by step, in turn; nil once they run out
	commit string
	did    []string
	alive  bool // the context deleteBranch got was not over
}

func (f *scriptedForge) step(name, arg string) error {
	f.did = append(f.did, name+" "+arg)

	if left := f.fail[name]; len(left) > 0 {
		f.fail[name] = left[1:]

		return left[0]
	}

	return nil
}

func (f *scriptedForge) branchFrom(_ context.Context, _ RepoRef, baseRef string) (string, error) {
	return "sha", f.step("from", baseRef)
}

func (f *scriptedForge) createBranch(_ context.Context, _ RepoRef, _, branch string) error {
	return f.step("branch", branch)
}

func (f *scriptedForge) commitFile(_ context.Context, _ RepoRef, p Proposal) (string, error) {
	return f.commit, f.step("commit", p.Path)
}

func (f *scriptedForge) commitFiles(_ context.Context, _ RepoRef, p Proposal) ([]string, error) {
	return []string{"c1", "c2"}, f.step("commits", ProposalPaths(p))
}

func (f *scriptedForge) openRequest(_ context.Context, _ RepoRef, p Proposal) (gitRequest, error) {
	return gitRequest{URL: "u", Number: 1, Commit: "head"}, f.step("open", p.Branch)
}

func (f *scriptedForge) deleteBranch(ctx context.Context, _ RepoRef, branch string) error {
	f.alive = ctx.Err() == nil

	return f.step("delete", branch)
}

func TestProposeFailures(t *testing.T) {
	refused := func(code int, message string) error {
		return gitForgeStatusError{code: code, message: message, err: errors.New(message)}
	}
	taken := refused(422, "Reference already exists")
	boom := errors.New("boom")
	files := []ProposalFile{{Path: "a"}, {Path: "b"}}

	for _, tc := range []struct {
		name  string
		p     Proposal
		fail  map[string][]error
		did   string
		err   string
		quiet bool
	}{
		{"all well", Proposal{Path: "f"}, nil, "from main, branch ichor/t-0001, commit f, open ichor/t-0001", "", false},
		{"no such base", Proposal{Path: "f"}, map[string][]error{"from": {ErrNotFound}}, "from main", "the token cannot see ops/fleet, or it has no branch main", false},
		{"base unreadable", Proposal{Path: "f"}, map[string][]error{"from": {boom}}, "from main", "boom", false},
		{"name taken", Proposal{Path: "f"}, map[string][]error{"branch": {taken}}, "from main, branch ichor/t-0001, branch ichor/t-0002, commit f, open ichor/t-0002", "", false},
		{"chosen name taken", Proposal{Path: "f", Branch: "mine"}, map[string][]error{"branch": {taken}}, "from main, branch mine, branch mine-0001, commit f, open mine-0001", "", false},
		// Nothing was created: nothing to delete, and the branch in the way is not Ichor's.
		{"taken twice", Proposal{Path: "f"}, map[string][]error{"branch": {taken, taken}}, "from main, branch ichor/t-0001, branch ichor/t-0002", "Reference already exists", false},
		{"branch not found", Proposal{Path: "f"}, map[string][]error{"branch": {ErrNotFound}}, "from main, branch ichor/t-0001", "the token cannot see ops/fleet, or it has no branch main", false},
		{"commit fails", Proposal{Path: "f"}, map[string][]error{"commit": {boom}}, "from main, branch ichor/t-0001, commit f, delete ichor/t-0001", "boom", false},
		{"file changed", Proposal{Path: "f"}, map[string][]error{"commit": {refused(409, "f does not match")}}, "from main, branch ichor/t-0001, commit f, delete ichor/t-0001", "the file changed on main since you opened it: reload and try again", false},
		{"a file changed", Proposal{Files: files}, map[string][]error{"commits": {refused(409, "x")}}, "from main, branch ichor/t-0001, commits a, b, delete ichor/t-0001", "a staged file changed on main since you opened it: open each again and stage it again", false},
		{"a named file changed", Proposal{Files: files}, map[string][]error{"commits": {gitFileError{"b", refused(409, "x")}}}, "from main, branch ichor/t-0001, commits a, b, delete ichor/t-0001", "b changed on main since you opened it: open it again and stage it again", false},
		{"request refused", Proposal{Path: "f"}, map[string][]error{"open": {boom}, "delete": {boom}}, "from main, branch ichor/t-0001, commit f, open ichor/t-0001, delete ichor/t-0001", "boom", false},
	} {
		t.Run(tc.name, func(t *testing.T) {
			fixSuffix(t)

			f := &scriptedForge{fail: tc.fail, commit: "c"}
			tc.p.BaseRef, tc.p.Title = "main", "T"

			// The proposal's own clock may be what ran out: the clean-up has its own.
			ctx, cancel := context.WithCancel(context.Background())
			cancel()

			res, err := Propose(ctx, f, testRepo, tc.p)
			if (tc.err == "") != (err == nil) || err != nil && err.Error() != tc.err {
				t.Errorf("error %v, want %q", err, tc.err)
			}

			if err != nil && (res.URL != "" || res.Branch != "") {
				t.Errorf("a failure with a result: %+v", res)
			}

			if did := strings.Join(f.did, ", "); did != tc.did {
				t.Errorf("did  %s\nwant %s", did, tc.did)
			}

			if strings.Contains(tc.did, "delete") && !f.alive {
				t.Error("the branch was deleted on a context already over")
			}
		})
	}
}

// The commit told is the last one made, else the request's head.
func TestProposeCommit(t *testing.T) {
	for _, tc := range []struct {
		p      Proposal
		commit string
		want   string
	}{
		{Proposal{Path: "f"}, "c", "c"},
		{Proposal{Path: "f"}, "", "head"},
		{Proposal{Files: []ProposalFile{{Path: "a"}, {Path: "b"}}}, "", "c2"},
	} {
		tc.p.Branch = "b"
		if res, err := Propose(context.Background(), &scriptedForge{commit: tc.commit}, testRepo, tc.p); err != nil || res.Commit != tc.want {
			t.Errorf("%+v: commit %q, %v, want %q", tc.p, res.Commit, err, tc.want)
		}
	}
}

func TestBranchTaken(t *testing.T) {
	for _, tc := range []struct {
		code    int
		message string
		want    bool
	}{
		{409, "", true}, {422, "Reference already exists", true}, {400, "Branch already exists", true},
		{422, "Reference does not exist", false}, {400, "bad ref", false}, {500, "already exists", false},
	} {
		if got := branchTaken(gitForgeStatusError{code: tc.code, err: errors.New(tc.message)}); got != tc.want {
			t.Errorf("%d %s: %v", tc.code, tc.message, got)
		}
	}

	if branchTaken(nil) || branchTaken(errors.New("already exists")) {
		t.Error("an error with no status is a taken branch")
	}
}

func TestCheckProposal(t *testing.T) {
	const host, repo = `{"kind":"gitea","baseURL":"https://git.example.org"}`, "https://git.example.org/ops/fleet"

	good := func() Proposal {
		return Proposal{RepoURL: " " + repo + " ", BaseRef: " main ", Path: "/a/f.yaml ", Content: "x", FileSha: " s ", Message: " m ", Title: " t ", Branch: " b "}
	}

	h, ref, p, err := CheckProposal(host, good())
	if err != nil || h.HostName() != "git.example.org" || ref.Full() != "ops/fleet" ||
		p.BaseRef != "main" || p.Path != "a/f.yaml" || p.FileSha != "s" || p.Message != "m" || p.Title != "t" || p.Branch != "b" {
		t.Fatalf("%+v, %v", p, err)
	}

	many := func(n int) []ProposalFile {
		var out []ProposalFile
		for i := range n {
			out = append(out, ProposalFile{Path: fmt.Sprintf("f%d", i)})
		}

		return out
	}
	withFiles := func(files ...ProposalFile) func(*Proposal) {
		return func(p *Proposal) {
			p.Path, p.Content, p.FileSha, p.Files = "", "", "", append([]ProposalFile{}, files...)
		}
	}

	for _, tc := range []struct {
		name string
		edit func(*Proposal)
		want string // "" for accepted
	}{
		{"exactly 1 MiB", func(p *Proposal) { p.Content = strings.Repeat("x", MaxFile) }, ""},
		{"over 1 MiB", func(p *Proposal) { p.Content = strings.Repeat("x", MaxFile+1) }, "over 1 MiB"},
		{"another host", func(p *Proposal) { p.RepoURL = "https://evil.example.org/ops/fleet" }, "not on the Git host"},
		{"no path", func(p *Proposal) { p.Path = " / " }, "not a file path"},
		{"the root", func(p *Proposal) { p.Path = "." }, "not a file path"},
		{"an unclean path", func(p *Proposal) { p.Path = "a//b" }, "not a file path"},
		{"out of the repository", func(p *Proposal) { p.Path = "a/../../b" }, "leaves the repository"},
		{"no message", func(p *Proposal) { p.Message = " " }, "no commit message"},
		{"no title", func(p *Proposal) { p.Title = " " }, "no title"},
		{"no branch", func(p *Proposal) { p.Branch = "" }, ""},
		{"a bad branch", func(p *Proposal) { p.Branch = "a b" }, "not a branch name"},
		{"a branch with ..", func(p *Proposal) { p.Branch = "a..b" }, "not a branch name"},
		{"the tracked branch", func(p *Proposal) { p.Branch = "main" }, "not on main"},
		{"files", withFiles(ProposalFile{Path: "/a "}, ProposalFile{Path: "b", FileSha: " s ", Delete: true}), ""},
		{"20 files", withFiles(many(20)...), ""},
		{"21 files", withFiles(many(21)...), "propose at most 20"},
		{"no file", withFiles(), "no file to propose"},
		{"a file twice", withFiles(ProposalFile{Path: "a"}, ProposalFile{Path: "/a/"}), "twice"},
		{"a file of 1 MiB", withFiles(ProposalFile{Path: "a", Content: strings.Repeat("x", MaxFile)}), ""},
		{"a file too large", withFiles(ProposalFile{Path: "a", Content: strings.Repeat("x", MaxFile+1)}), "over 1 MiB"},
		{"a blind deletion", withFiles(ProposalFile{Path: "a", FileSha: " ", Delete: true}), "needs the sha"},
		{"a file out of it", withFiles(ProposalFile{Path: "../a"}), "leaves the repository"},
		{"files and a path", func(p *Proposal) { p.Content, p.FileSha, p.Files = "", "", many(1) }, "not both"},
		{"files and content", func(p *Proposal) { p.Path, p.FileSha, p.Files = "", "", many(1) }, "not both"},
		{"files and a sha", func(p *Proposal) { p.Path, p.Content, p.Files = "", "", many(1) }, "not both"},
	} {
		p := good()
		tc.edit(&p)

		_, _, got, err := CheckProposal(host, p)
		if (tc.want == "") != (err == nil) || err != nil && !strings.Contains(err.Error(), tc.want) {
			t.Errorf("%s: %v, want %q", tc.name, err, tc.want)
		}

		if tc.name == "files" && (ProposalPaths(got) != "a, b" || got.Files[1].FileSha != "s" || !got.Files[1].Delete) {
			t.Errorf("files %+v", got.Files)
		}
	}
}

func TestSlugLength(t *testing.T) {
	for in, want := range map[string]string{
		strings.Repeat("a", 40):        strings.Repeat("a", 40),
		strings.Repeat("a", 41):        strings.Repeat("a", 40),
		strings.Repeat("a", 39) + " b": strings.Repeat("a", 39),
		"  Été: bump!  ":               "t-bump",
		"!!!":                          "change",
	} {
		if got := Slug(in); got != want {
			t.Errorf("Slug(%q) = %q, want %q", in, got, want)
		}
	}

	if a, b := BranchSuffix(), BranchSuffix(); len(a) != 4 || len(b) != 4 || !BranchName.MatchString(a) {
		t.Errorf("suffixes %q %q", a, b)
	}
}

func TestBranchFromEmptyAnswer(t *testing.T) {
	const ref = "GET /api/v3/repos/ops/fleet/git/ref/heads/main"

	for body, want := range map[string]string{`{}`: "no commit for main", `<html>`: "unreadable answer"} {
		srv := newFakeForge(t, map[string][]forgeAnswer{ref: {{Status: http.StatusOK, Body: body}}})
		if _, err := testForge(t, hostJSON(KindGitHub, srv.URL)).branchFrom(context.Background(), testRepo, "main"); err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("%s: %v, want %q", body, err, want)
		}
	}
}
