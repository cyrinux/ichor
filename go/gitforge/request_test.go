package gitforge

import (
	"context"
	"testing"
)

// A merge request is "locked" while GitLab merges it: still open. Read as closed, the phone
// would announce it closed and never look again, so its merge would never be told.
func TestRequestStates(t *testing.T) {
	const gitlab, github = "GET /api/v4/projects/ops%2Ffleet/merge_requests/7", "GET /api/v3/repos/ops/fleet/pulls/7"

	for _, tc := range []struct {
		name, kind, path, body string
		want                   RequestState
	}{
		{"opened", KindGitLab, gitlab, `{"state":"opened","sha":"h","merge_commit_sha":"m"}`, RequestState{State: RequestOpen, HeadSHA: "h"}},
		{"locked while merging", KindGitLab, gitlab, `{"state":"locked","sha":"h"}`, RequestState{State: RequestOpen, HeadSHA: "h"}},
		{"closed", KindGitLab, gitlab, `{"state":"closed","sha":"h"}`, RequestState{State: RequestClosed, HeadSHA: "h"}},
		{"merge commit", KindGitLab, gitlab, `{"state":"merged","sha":"h","merge_commit_sha":"m","squash_commit_sha":"s"}`, RequestState{State: RequestMerged, HeadSHA: "h", MergeSHA: "m"}},
		{"squashed, fast-forwarded", KindGitLab, gitlab, `{"state":"merged","sha":"h","squash_commit_sha":"s"}`, RequestState{State: RequestMerged, HeadSHA: "h", MergeSHA: "s"}},
		{"open", KindGitHub, github, `{"state":"open","merge_commit_sha":"test","head":{"sha":"h"}}`, RequestState{State: RequestOpen, HeadSHA: "h"}},
		{"dropped", KindGitHub, github, `{"state":"closed","merge_commit_sha":"test","head":{"sha":"h"}}`, RequestState{State: RequestClosed, HeadSHA: "h"}},
		{"merged", KindGitHub, github, `{"state":"closed","merged":true,"merge_commit_sha":"m","head":{"sha":"h"}}`, RequestState{State: RequestMerged, HeadSHA: "h", MergeSHA: "m"}},
	} {
		t.Run(tc.kind+" "+tc.name, func(t *testing.T) {
			srv := newFakeForge(t, map[string][]forgeAnswer{tc.path: okBody(tc.body)})

			got, err := testForge(t, hostJSON(tc.kind, srv.URL)).Request(context.Background(), testRepo, 7)
			if err != nil || got != tc.want {
				t.Errorf("got %+v, %v, want %+v", got, err, tc.want)
			}
		})
	}
}
