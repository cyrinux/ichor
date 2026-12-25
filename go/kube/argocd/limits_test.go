package argocd

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/cyrinux/ichor/go/kube"
	"github.com/cyrinux/ichor/go/kube/kubetest"
)

// The limits of a freeze are the last values accepted.
func TestFreezeLimits(t *testing.T) {
	names := func(n int) []string {
		out := make([]string, n)
		for i := range out {
			out[i] = fmt.Sprintf("app-%d", i)
		}

		return out
	}

	for _, tc := range []struct {
		name string
		opts FreezeOptions
		want string
	}{
		{"5 minutes", FreezeOptions{Applications: []string{"a"}, Minutes: 5}, ""},
		{"4 minutes", FreezeOptions{Applications: []string{"a"}, Minutes: 4}, "a freeze lasts 5 minutes to 7 days"},
		{"7 days", FreezeOptions{Applications: []string{"*"}, Minutes: 7 * 24 * 60}, ""},
		{"over 7 days", FreezeOptions{Applications: []string{"*"}, Minutes: 7*24*60 + 1}, "a freeze lasts 5 minutes to 7 days"},
		{"20 apps", FreezeOptions{Applications: names(20), Minutes: 5}, ""},
		{"21 apps", FreezeOptions{Applications: names(21), Minutes: 5}, "at most 20"},
		{"21 namespaces", FreezeOptions{Namespaces: names(21), Minutes: 5}, "at most 20"},
		{"a reason of 200", FreezeOptions{Namespaces: []string{"a"}, Minutes: 5, Reason: strings.Repeat("é", 200)}, ""},
		{"a reason of 201", FreezeOptions{Namespaces: []string{"a"}, Minutes: 5, Reason: strings.Repeat("é", 201)}, "longer than 200"},
	} {
		if _, err := NewFreeze(tc.opts, argoTestNow); (tc.want == "") != (err == nil) || err != nil && !strings.Contains(err.Error(), tc.want) {
			t.Errorf("%s: %v, want %q", tc.name, err, tc.want)
		}
	}
}

func TestExtendFreezeLimits(t *testing.T) {
	now := time.Date(2026, 10, 5, 12, 0, 0, 0, time.UTC)

	e, err := NewFreeze(FreezeOptions{Applications: []string{"a"}, Minutes: 60}, now)
	if err != nil || e.window.Duration != "60m" {
		t.Fatalf("%+v, %v", e.window, err)
	}

	// Up to exactly 7 days from now.
	longest, err := extendArgoFreeze(e, 7*24*60-60, now)
	if err != nil || longest.window.Duration != "10080m" || longest.record.ExpiresAt != "2026-10-12T12:00:00Z" || longest.record.Window != longest.id || longest.id == e.id {
		t.Errorf("%+v %+v, %v", longest.window, longest.record, err)
	}

	if e.record.ExpiresAt != "2026-10-05T13:00:00Z" {
		t.Errorf("the freeze extended was changed in place: %+v", e.record)
	}

	if _, err := extendArgoFreeze(e, 7*24*60-59, now); err == nil || err.Error() != "a freeze ends at most 7 days from now" {
		t.Errorf("a minute over: %v", err)
	}

	if _, err := extendArgoFreeze(e, 4, now); err == nil {
		t.Error("extended by 4 minutes")
	}

	broken := e
	broken.window.Duration = "an hour"

	if _, err := extendArgoFreeze(broken, 60, now); err == nil || !strings.Contains(err.Error(), "unreadable freeze duration") {
		t.Errorf("unreadable: %v", err)
	}

	expired := e
	expired.expired = true

	if _, err := extendArgoFreeze(expired, 60, now); !errors.Is(err, errArgoWindowGone) {
		t.Errorf("expired: %v", err)
	}

	foreign := e
	foreign.record = nil

	if _, err := extendArgoFreeze(foreign, 60, now); !errors.Is(err, errArgoNotIchor) {
		t.Errorf("not Ichor's: %v", err)
	}
}

// A freeze that names something of another project, or nothing at all, would freeze nothing.
func TestFreezeScopeMatches(t *testing.T) {
	var apps []Object
	if err := json.Unmarshal([]byte(`[
	  {"metadata":{"name":"web"},"spec":{"project":"shop","destination":{"namespace":"front"}}},
	  {"metadata":{"name":"db"},"spec":{"project":"data","destination":{"namespace":"pg"}}}]`), &apps); err != nil {
		t.Fatal(err)
	}

	for _, tc := range []struct {
		opts FreezeOptions
		want string
	}{
		{FreezeOptions{Applications: []string{"web"}}, ""},
		{FreezeOptions{Applications: []string{"*"}}, ""},
		{FreezeOptions{Namespaces: []string{"front", "*"}}, ""},
		{FreezeOptions{Applications: []string{"web", "db"}}, "no app of project shop is named db"},
		{FreezeOptions{Applications: []string{"front"}}, "no app of project shop is named front"},
		{FreezeOptions{Namespaces: []string{"pg"}}, "no app of project shop deploys to namespace pg"},
	} {
		if err := argoFreezeScopeMatches(tc.opts, "shop", apps); (tc.want == "") != (err == nil) || err != nil && !strings.Contains(err.Error(), tc.want) {
			t.Errorf("%+v: %v, want %q", tc.opts, err, tc.want)
		}
	}
}

func TestParseOptions(t *testing.T) {
	if o, err := ParseSyncOptions(" "); err != nil || o.Prune {
		t.Errorf("no sync options: %+v, %v", o, err)
	}

	if o, err := ParseSyncOptions(`{"prune":true,"historyId":7}`); err != nil || !o.Prune || o.HistoryID != 7 {
		t.Errorf("sync options: %+v, %v", o, err)
	}

	if _, err := ParseSyncOptions(`{`); err == nil {
		t.Error("bad sync options accepted")
	}

	if o, err := ParseFreezeOptions(""); err != nil || o.Minutes != 0 {
		t.Errorf("no freeze options: %+v, %v", o, err)
	}

	if o, err := ParseFreezeOptions(`{"minutes":30}`); err != nil || o.Minutes != 30 {
		t.Errorf("freeze options: %+v, %v", o, err)
	}

	if _, err := ParseFreezeOptions(`{`); err == nil {
		t.Error("bad freeze options accepted")
	}
}

func TestGlobClassesAndEscapes(t *testing.T) {
	for _, c := range []struct {
		pattern, s string
		want       bool
	}{
		{"web-?", "web-1", true},
		{"web-?", "web-", false},
		{"a[bc]d", "acd", true},
		{"a[bc]d", "abcd", false},
		{"a[bc]de", "acde", true}, // what follows a class counts
		{"a[bc]de", "acd", false},
		{"[]", "[]", true}, // the same text, read literally
		{"x[]", "x", false},
		{"}a", "}a-", false},
		{"a}*", "a}b", true}, // a brace that opens nothing is literal
		{"{a,{b,c}}-x", "c-x", true},
		{"{a,b", "a", false},
		{`a\`, `a\b`, false},
		{`*\`, `ab\`, true}, // a last backslash escapes nothing
		{`\?x*`, "?xy", true},
		{`\?x*`, "axy", false},
	} {
		if got := argoGlobMatch(c.pattern, c.s); got != c.want {
			t.Errorf("%q ~ %q: %v", c.pattern, c.s, got)
		}
	}
}

func TestWindowSelectors(t *testing.T) {
	app := App{Name: "web", Destination: Dest{Namespace: "front", Server: "https://k8s", Name: "prod"}}

	for _, tc := range []struct {
		name string
		w    WindowObject
		want bool
	}{
		{"nothing selected", WindowObject{}, false},
		{"nothing selected, all of it", WindowObject{AndOperator: true}, false},
		{"either", WindowObject{Applications: []string{"web"}, Namespaces: []string{"back"}}, true},
		{"both asked, one matches", WindowObject{Applications: []string{"web"}, Namespaces: []string{"back"}, AndOperator: true}, false},
		{"both match", WindowObject{Applications: []string{"w*"}, Namespaces: []string{"front"}, AndOperator: true}, true},
		{"the cluster by name", WindowObject{Clusters: []string{"prod"}}, true},
		{"the cluster by address", WindowObject{Clusters: []string{"https://*"}}, true},
		{"another cluster", WindowObject{Clusters: []string{"dev"}}, false},
	} {
		if got := argoWindowMatches(tc.w, app); got != tc.want {
			t.Errorf("%s: %v", tc.name, got)
		}
	}
}

func TestLevels(t *testing.T) {
	for _, tc := range []struct {
		name string
		app  App
		want string
	}{
		{"fine", App{Health: "Healthy", Sync: "Synced"}, kube.HealthOK},
		{"degraded", App{Health: "Degraded", Sync: "Synced"}, kube.HealthCritical},
		{"missing", App{Health: "Missing", Sync: "Synced"}, kube.HealthCritical},
		{"sync failed", App{Health: "Healthy", Sync: "Synced", Operation: &Operation{Phase: "Failed"}}, kube.HealthCritical},
		{"sync error", App{Health: "Healthy", Sync: "Synced", Operation: &Operation{Phase: "Error"}}, kube.HealthCritical},
		{"syncing", App{Health: "Healthy", Sync: "Synced", Operation: &Operation{Phase: "Running"}}, kube.HealthOK},
		{"cannot compare", App{Health: "Healthy", Sync: "Synced", Conditions: []Condition{{Type: "ComparisonError"}}}, kube.HealthCritical},
		{"a warning condition", App{Health: "Healthy", Sync: "Synced", Conditions: []Condition{{Type: "OrphanedResourceWarning"}}}, kube.HealthOK},
		{"drifts", App{Health: "Healthy", Sync: "OutOfSync"}, kube.HealthWarning},
		{"rolls out", App{Health: "Progressing", Sync: "Synced"}, kube.HealthWarning},
		{"unknown", App{Health: "Unknown", Sync: "Synced"}, kube.HealthWarning},
		{"suspended", App{Health: "Suspended", Sync: "Synced"}, kube.HealthIdle},
		{"suspended and drifting", App{Health: "Suspended", Sync: "OutOfSync"}, kube.HealthWarning},
	} {
		if got := argoLevel(tc.app); got != tc.want {
			t.Errorf("%s: %s, want %s", tc.name, got, tc.want)
		}
	}
}

func TestAppSetLevels(t *testing.T) {
	owned := func(level string) App {
		return App{Namespace: "argocd", Level: level, Owner: &Owner{Kind: "ApplicationSet", Name: "set"}}
	}
	other := owned(kube.HealthCritical)
	other.Owner = &Owner{Kind: "ApplicationSet", Name: "another"}
	elsewhere := owned(kube.HealthCritical)
	elsewhere.Namespace = "tenant"
	parent := owned(kube.HealthCritical)
	parent.Owner = &Owner{Kind: "Application", Name: "set"}

	for _, tc := range []struct {
		name, conditions string
		apps             []App
		count            int
		want             string
	}{
		{"nothing yet", `[]`, nil, 0, kube.HealthIdle},
		{"generates none", `[{"type":"ResourcesUpToDate","status":"True"}]`, nil, 0, kube.HealthOK},
		{"cannot generate", `[{"type":"ErrorOccurred","status":"True"}]`, nil, 0, kube.HealthCritical},
		{"no error", `[{"type":"ErrorOccurred","status":"False"}]`, nil, 0, kube.HealthOK},
		{"its worst app", `[]`, []App{owned(kube.HealthOK), owned(kube.HealthWarning), owned(kube.HealthOK)}, 3, kube.HealthWarning},
		{"suspended apps", `[{"type":"ResourcesUpToDate","status":"True"}]`, []App{owned(kube.HealthIdle)}, 1, kube.HealthIdle},
		{"only its own", `[]`, []App{other, elsewhere, parent, owned(kube.HealthOK), {Namespace: "argocd"}}, 1, kube.HealthOK},
	} {
		var set argoAppSetObject
		if err := json.Unmarshal([]byte(`{"metadata":{"name":"set","namespace":"argocd"},"status":{"conditions":`+tc.conditions+`}}`), &set); err != nil {
			t.Fatal(err)
		}

		if got := mapArgoAppSet(set, tc.apps); got.Level != tc.want || got.Apps != tc.count {
			t.Errorf("%s: %s with %d apps, want %s with %d", tc.name, got.Level, got.Apps, tc.want, tc.count)
		}
	}
}

func TestHistory(t *testing.T) {
	const sha1, sha2 = "1111111aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "2222222bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"

	list := []argoHistoryObject{
		{ID: 1, Revision: sha1, Source: json.RawMessage(`{"repoURL":"https://git.example.org/o/r","targetRevision":"main"}`)},
		{ID: 2, Revisions: []string{"9.0.0", sha2}, Sources: json.RawMessage(`[{"repoURL":"https://charts.example.org","chart":"redis","targetRevision":"9.x"},{"repoURL":"https://git.example.org/o/v"}]`), InitiatedBy: argoInitiator{Automated: true}},
		{ID: 3, Revision: sha1, Source: json.RawMessage(`{}`), InitiatedBy: argoInitiator{Username: "ada"}},
	}

	want := []History{
		{ID: 3, Revision: sha1, InitiatedBy: "ada"},
		{ID: 2, Revision: "9.0.0", TargetRevision: "9.x", Chart: "redis", InitiatedBy: "automated", URL: "https://git.example.org/o/v/commit/" + sha2},
		{ID: 1, Revision: sha1, TargetRevision: "main", URL: "https://git.example.org/o/r/commit/" + sha1},
	}
	if got := argoHistoryOf(list); !equalJSON(t, got, want) {
		t.Error("history")
	}

	many := make([]argoHistoryObject, argoHistoryMax+3)
	for i := range many {
		many[i].ID = int64(i)
	}

	if got := argoHistoryOf(many); len(got) != argoHistoryMax || got[0].ID != int64(len(many)-1) {
		t.Errorf("%d entries, the first %d", len(got), got[0].ID)
	}
}

// More revisions than sources (the spec changed since) are not paired past the end.
func TestRevisionURLUnpaired(t *testing.T) {
	const sha = "1111111aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

	git := SourceObject{RepoURL: "https://git.example.org/o/r"}
	chart := SourceObject{RepoURL: "https://git.example.org/charts", Chart: "x"}

	for _, tc := range []struct {
		name      string
		sources   []SourceObject
		revisions []string
		want      string
	}{
		{"past the end", []SourceObject{chart}, []string{"1.0", sha}, ""},
		{"a chart's", []SourceObject{chart, git}, []string{sha, "main"}, ""},
		{"the second", []SourceObject{chart, git}, []string{"1.0", sha}, "https://git.example.org/o/r/commit/" + sha},
	} {
		if got := argoRevisionURL(tc.sources, tc.revisions, ""); got != tc.want {
			t.Errorf("%s: %q, want %q", tc.name, got, tc.want)
		}
	}
}

func TestOperationProgress(t *testing.T) {
	app := MapApp(func() Object {
		var o Object
		if err := json.Unmarshal([]byte(`{"status":{
		  "resources":[
		    {"kind":"ConfigMap","name":"synced","syncWave":0},{"kind":"ConfigMap","name":"pruned","syncWave":0},{"kind":"ConfigMap","name":"kept","syncWave":0},
		    {"kind":"ConfigMap","name":"same","syncWave":1,"status":"Synced"},
		    {"kind":"ConfigMap","name":"failed","syncWave":2,"status":"OutOfSync"},{"kind":"ConfigMap","name":"waits","syncWave":3,"status":"OutOfSync"},
		    {"kind":"Job","name":"listed-hook","syncWave":9,"hook":true}],
		  "operationState":{"phase":"Running","operation":{"sync":{"revision":"asked","dryRun":true}},
		    "syncResult":{"revision":"","resources":[
		      {"kind":"ConfigMap","name":"synced","status":"Synced"},{"kind":"ConfigMap","name":"pruned","status":"Pruned"},{"kind":"ConfigMap","name":"kept","status":"PruneSkipped"},
		      {"kind":"ConfigMap","name":"failed","status":"SyncFailed","message":"denied"},
		      {"kind":"Job","name":"ok","hookType":"PreSync","hookPhase":"Succeeded"},
		      {"kind":"Job","name":"bad","hookType":"PreSync","hookPhase":"Failed"},
		      {"kind":"Job","name":"worse","hookType":"PreSync","hookPhase":"Error"},
		      {"kind":"Job","name":"runs","hookType":"PreSync","hookPhase":"Running"}]}}}}`), &o); err != nil {
			t.Fatal(err)
		}

		return o
	}(), nil)

	op := app.Operation
	if op.Total != 10 || op.Done != 5 || op.Wave != 2 || !slices.Equal(op.Waves, []int{0, 1, 2, 3}) || op.Revision != "asked" || !op.DryRun {
		t.Errorf("operation %+v", op)
	}

	var failed []string
	for _, f := range op.Failed {
		failed = append(failed, f.Name)
	}

	if !slices.Equal(failed, []string{"failed", "bad", "worse"}) {
		t.Errorf("failed %v", failed)
	}
}

func TestAutoPruneAndRevisions(t *testing.T) {
	for policy, want := range map[string]bool{
		`null`:                         false,
		`{}`:                           false,
		`{"automated":{}}`:             false,
		`{"automated":{"prune":true}}`: true,
		`{"automated":{"prune":true,"enabled":true}}`:  true,
		`{"automated":{"prune":true,"enabled":false}}`: false,
	} {
		var app Object
		if err := json.Unmarshal([]byte(`{"spec":{"syncPolicy":`+policy+`}}`), &app); err != nil {
			t.Fatal(err)
		}

		if got := argoAutoPrune(app); got != want {
			t.Errorf("%s: %v", policy, got)
		}
	}

	var app Object
	if argoAppliedRevision(app) != "" {
		t.Error("a revision before the first sync")
	}

	app.Status.History = []argoHistoryObject{{Revision: "old"}, {Revisions: []string{"a", "b"}}}
	if got := argoAppliedRevision(app); got != "a, b" {
		t.Errorf("applied %q", got)
	}
}

func TestReadShowsPodsIconsAndErrors(t *testing.T) {
	const base = "/apis/argoproj.io/v1alpha1/"

	api := kubetest.New(t, map[string]string{
		"GET /apis": `{"groups":[{"name":"argoproj.io","preferredVersion":{"version":"v1alpha1"}}]}`,
		"GET " + base + "applications": `{"items":[
		  {"metadata":{"name":"bad","namespace":"argocd","annotations":{"a":"1"}},"spec":{"destination":{"namespace":"front"}},"status":{"health":{"status":"Degraded"},"sync":{"status":"Synced"}}},
		  {"metadata":{"name":"good","namespace":"argocd"},"spec":{"destination":{"namespace":"back"}},"status":{"health":{"status":"Healthy"},"sync":{"status":"Synced"}}}]}`,
		"GET " + base + "applicationsets": `not JSON`,
		"GET " + base + "appprojects":     `{"items":[]}`,
	})

	var asked []string

	env := Env{
		Client:  api.KubeClient(t),
		Error:   func(error) error { return errors.New("worded") },
		Version: func(context.Context) string { return "v3.1.0" },
		Icon: func(a App, annotations, _ map[string]string) (string, string, string) {
			return a.Name + annotations["a"], "", ""
		},
		UnhealthyPods: func(_ context.Context, namespaces []string) ([]kube.Pod, error) {
			asked = namespaces

			return []kube.Pod{{Namespace: "front", Name: "front-1"}, {Namespace: "back", Name: "back-1"}}, nil
		},
	}

	s, err := Read(context.Background(), env)
	if err != nil || len(s.Apps) != 2 {
		t.Fatalf("%+v, %v", s, err)
	}

	if s.AppSetsError != "worded" || s.Version != "v3.1.0" || s.Apps[0].Icon != "bad1" || s.Apps[1].Icon != "good" {
		t.Errorf("status %+v", s)
	}

	if !slices.Equal(asked, []string{"front"}) || len(s.Apps[0].UnhealthyPods) != 1 || len(s.Apps[1].UnhealthyPods) != 0 {
		t.Errorf("asked %v, apps %+v", asked, s.Apps)
	}

	// The pods are an extra: without them the apps are still listed.
	env.UnhealthyPods = func(context.Context, []string) ([]kube.Pod, error) { return nil, errors.New("boom") }
	if s, err := Read(context.Background(), env); err != nil || len(s.Apps) != 2 {
		t.Errorf("no pods: %+v, %v", s, err)
	}

	if msg := (Env{}).sectionError(errors.New("plain")); msg != "plain" {
		t.Errorf("unworded %q", msg)
	}
}
