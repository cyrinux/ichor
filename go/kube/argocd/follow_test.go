package argocd

import (
	"context"
	"errors"
	"slices"
	"strings"
	"sync/atomic"
	"testing"
	"time"

	"github.com/cyrinux/ichor/go/kube"
	"github.com/cyrinux/ichor/go/kube/kubetest"
)

// followStart is when the followed syncs of these tests were asked for.
var followStart = time.Date(2026, 10, 5, 12, 0, 0, 0, time.UTC)

// opAt is an operation in phase that started at after followStart.
func opAt(at time.Duration, phase string) *Operation {
	return &Operation{Phase: phase, StartedAt: followStart.Add(at).UnixMilli()}
}

// followRead is one read of the followed app and what the follow says of it.
type followRead struct {
	op                  *Operation
	pending, terminated bool

	emits string // "" when nothing is emitted
	ends  string // the result, "" while it goes on
	err   error
}

func TestFollowSteps(t *testing.T) {
	grace := FollowGrace
	FollowGrace = 2

	t.Cleanup(func() { FollowGrace = grace })

	last := opAt(-time.Hour, SyncSucceeded)

	for _, tc := range []struct {
		name  string
		reads []followRead
	}{
		{"runs and succeeds", []followRead{
			{op: last, pending: true, emits: SyncPending},
			{op: opAt(time.Second, SyncRunning), emits: SyncRunning},
			{op: opAt(time.Second, SyncSucceeded), emits: SyncSucceeded, ends: SyncSucceeded},
		}},
		// The phone's clock may be ahead of the cluster's by followSkew, and no more.
		{"the clocks differ", []followRead{{op: opAt(-followSkew, SyncSucceeded), emits: SyncSucceeded, ends: SyncSucceeded}}},
		{"the clocks differ too much", []followRead{{op: opAt(-followSkew-time.Millisecond, SyncSucceeded), emits: SyncPending}}},
		// A sync that finished a moment before this one was asked for is within the skew, but it
		// was already over while this one waited: it is not this one.
		{"a sync just before", []followRead{
			{op: opAt(-time.Second, SyncSucceeded), pending: true, emits: SyncPending},
			{op: opAt(-time.Second, SyncSucceeded), emits: SyncPending},
			{op: opAt(time.Second, SyncFailed), emits: SyncFailed, ends: SyncFailed},
		}},
		{"one running while another waits", []followRead{
			{op: opAt(-time.Second, SyncRunning), pending: true, emits: SyncRunning},
			{op: opAt(-time.Second, SyncSucceeded), emits: SyncSucceeded, ends: SyncSucceeded},
		}},
		{"one terminating while another waits", []followRead{
			{op: opAt(-time.Second, "Terminating"), pending: true, emits: "Terminating"},
			{op: opAt(-time.Second, SyncSucceeded), emits: SyncSucceeded, ends: SyncSucceeded},
		}},
		{"never picked up", []followRead{
			{op: last, pending: true, emits: SyncPending}, {op: last, pending: true, emits: SyncPending},
			{op: last, pending: true, ends: "-", err: ErrSyncNotStarted},
		}},
		{"never any sync", []followRead{{emits: SyncPending}, {emits: SyncPending}, {ends: "-", err: ErrSyncNotStarted}}},
		{"never seen: the last one is told", []followRead{
			{op: last, emits: SyncPending}, {op: last, emits: SyncPending}, {op: last, emits: SyncSucceeded, ends: SyncSucceeded},
		}},
		{"asked to stop", []followRead{
			{op: opAt(0, "Terminating"), terminated: true, emits: "Terminating"},
			{op: opAt(0, SyncFailed), terminated: true, emits: SyncTerminated, ends: SyncTerminated},
		}},
		{"asked to stop too late", []followRead{{op: opAt(0, SyncSucceeded), terminated: true, emits: SyncSucceeded, ends: SyncSucceeded}}},
		{"an error is not a stop", []followRead{{op: opAt(0, SyncError), terminated: true, emits: SyncError, ends: SyncError}}},
	} {
		t.Run(tc.name, func(t *testing.T) {
			f := &follow{since: followStart}

			for i, r := range tc.reads {
				var emitted []string

				result, done, err := f.step(r.op, r.pending, r.terminated, func(p SyncProgress) { emitted = append(emitted, p.Phase) })
				if strings.Join(emitted, ",") != r.emits || done != (r.ends != "") || result != strings.Trim(r.ends, "-") || !errors.Is(err, r.err) {
					t.Errorf("read %d: emitted %v, %q %v %v, want %+v", i+1, emitted, result, done, err, r)
				}
			}
		})
	}
}

func TestSyncProgressOf(t *testing.T) {
	for _, tc := range []struct {
		op   Operation
		want SyncProgress
	}{
		{Operation{Phase: SyncRunning, Message: "m", Waves: []int{-1, 0, 5}, Wave: 5, Done: 3, Total: 9}, SyncProgress{Phase: SyncRunning, Message: "m", Wave: 3, Waves: 3, Done: 3, Total: 9}},
		{Operation{Phase: SyncRunning, Waves: []int{-1, 0}, Wave: -1}, SyncProgress{Phase: SyncRunning, Wave: 1, Waves: 2}},
		{Operation{Phase: SyncRunning}, SyncProgress{Phase: SyncRunning}},
		{Operation{Phase: SyncFailed, Message: "Operation Terminated"}, SyncProgress{Phase: SyncTerminated, Message: "Operation Terminated"}},
		{Operation{Phase: SyncSucceeded, Message: "terminated pods pruned"}, SyncProgress{Phase: SyncSucceeded, Message: "terminated pods pruned"}},
	} {
		if got := syncProgressOf(&tc.op); got != tc.want {
			t.Errorf("%+v: %+v", tc.op, got)
		}
	}
}

func TestFollowReadsTheApp(t *testing.T) {
	const path = "/apis/argoproj.io/v1alpha1/namespaces/argocd/applications/web"

	interval := FollowInterval
	FollowInterval = time.Millisecond

	t.Cleanup(func() { FollowInterval = interval })

	op := func(started, phase string) string {
		return `"status":{"operationState":{"phase":"` + phase + `","startedAt":"` + started + `"}}`
	}
	seq := []string{
		`{"operation":{"sync":{}},` + op("2026-10-05T11:59:58Z", SyncSucceeded) + `}`,
		`{"operation":null,` + op("2026-10-05T12:00:01Z", SyncRunning) + `}`,
		`{` + op("2026-10-05T12:00:01Z", SyncSucceeded) + `}`,
	}

	api := kubetest.New(t, map[string]string{"GET /apis": `{"groups":[{"name":"argoproj.io","preferredVersion":{"version":"v1alpha1"}}]}`})

	var reads atomic.Int32

	api.AnswerQuery = func(p, _ string) (string, bool) {
		if p != path {
			return "", false
		}

		return seq[min(int(reads.Add(1)), len(seq))-1], true
	}

	client := api.KubeClient(t)
	with := func(ctx context.Context, fn func(context.Context, kube.Client) error) error { return fn(ctx, client) }

	var phases []string

	got, err := Follow(context.Background(), with, kube.FollowFatal, "argocd", "web", followStart, func() bool { return false }, func(p SyncProgress) { phases = append(phases, p.Phase) })
	if err != nil || got != SyncSucceeded || !slices.Equal(phases, []string{SyncPending, SyncRunning, SyncSucceeded}) {
		t.Errorf("got %q %v, phases %v", got, err, phases)
	}

	if _, err := Follow(context.Background(), with, kube.FollowFatal, "argocd", "gone", followStart, func() bool { return false }, func(SyncProgress) {}); !kube.IsNotFound(err) {
		t.Errorf("an app that is gone: %v", err)
	}

	none := kubetest.New(t, map[string]string{"GET /apis": `{"groups":[]}`}).KubeClient(t)
	if _, _, err := readApp(context.Background(), none, "argocd", "web"); err == nil || err.Error() == "" || !kube.IsNotFound(err) {
		t.Errorf("no Argo CD: %v", err)
	}
}
