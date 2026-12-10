package ichorgo

import (
	"context"
	"encoding/json"
	"net/http"
	"slices"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"
)

// podActionIDs is the catalogue's order, as the apps list it.
var podActionIDs = []string{
	"logs", "previousLogs", "events", "explain", "logSearch", "liveFlows",
	"shell", "portForward", "yaml", "openOwner", "openNode",
	"pin", "share", "copyName", "addToHome", "delete",
}

func TestPodActionCatalogueOrderAndIDs(t *testing.T) {
	ids := make([]string, 0, len(podActionCatalogue))
	seen := map[string]bool{}

	for _, row := range podActionCatalogue {
		if seen[row.id] {
			t.Errorf("%s listed twice", row.id)
		}

		seen[row.id] = true
		ids = append(ids, row.id)

		for _, name := range row.access {
			if _, ok := kubeActionChecks[name]; !ok {
				t.Errorf("%s asks %s, which kubeActionChecks does not have", row.id, name)
			}
		}
	}

	if !slices.Equal(ids, podActionIDs) {
		t.Errorf("catalogue = %v\nwant %v", ids, podActionIDs)
	}
}

func TestPodChecksAskTheirPermission(t *testing.T) {
	want := map[string]string{
		"podLogs":        "get pods/log",
		"podEvents":      "list events",
		"portForwardPod": "create pods/portforward",
		"getPod":         "get pods",
	}

	for name, w := range want {
		needs := kubeActionChecks[name]
		if len(needs) != 1 || !needs[0].namespaced {
			t.Errorf("%s: %+v; want one namespaced need", name, needs)

			continue
		}

		a := needs[0].attrs
		got := a.Verb + " " + a.Resource
		if a.Subresource != "" {
			got += "/" + a.Subresource
		}

		if got != w || a.Group != "" {
			t.Errorf("%s asks %q (group %q), want %q", name, got, a.Group, w)
		}
	}
}

// podAccessRefusing is every check allowed but refused ones, denied in namespace.
func podAccessRefusing(namespace string, refused ...string) kubeActionAccess {
	out := allowAll(namespace)
	for _, name := range refused {
		out.Actions[name] = kubeAccess{Verb: "create", Resource: name, Namespace: namespace, Reason: "RBAC: no rule"}
	}

	return out
}

func podActionsByID(l podActionList) map[string]podAction {
	out := map[string]podAction{}
	for _, a := range l.Actions {
		out[a.ID] = a
	}

	return out
}

func podActionIDsOf(l podActionList) []string {
	ids := []string{}
	for _, a := range l.Actions {
		ids = append(ids, a.ID)
	}

	return ids
}

func TestBuildPodActions(t *testing.T) {
	healthy := kubePod{Namespace: "web", Name: "api-5d8f-x1", Status: "Running", Healthy: true, Ready: 1, Containers: 1, Node: "node-1", Owner: "ReplicaSet/api-5d8f"}
	restarted := healthy
	restarted.Restarts, restarted.Status, restarted.Healthy = 3, "CrashLoopBackOff", false
	bare := kubePod{Namespace: "web", Name: "lonely", Status: "Pending"}
	terminating := healthy
	terminating.Status = "Terminating"

	unknown := allowAll("web")
	for name := range unknown.Actions {
		unknown.Actions[name] = kubeAccess{Allowed: true, Unknown: true}
	}

	cases := []struct {
		name     string
		pod      kubePod
		found    bool
		flows    bool
		client   podActionsClient
		access   kubeActionAccess
		wantIDs  []string
		disabled []string // with denied filled
		check    func(*testing.T, map[string]podAction)
	}{
		{
			name: "full role", pod: healthy, found: true, access: allowAll("web"),
			wantIDs: []string{"logs", "events", "shell", "portForward", "yaml", "openOwner", "openNode", "pin", "share", "copyName", "delete"},
			check: func(t *testing.T, by map[string]podAction) {
				if o := by["openOwner"].Target; o == nil || *o != (podActionTarget{Kind: "Deployment", Namespace: "web", Name: "api"}) {
					t.Errorf("openOwner target = %+v", o)
				}

				if n := by["openNode"].Target; n == nil || *n != (podActionTarget{Kind: "Node", Name: "node-1"}) {
					t.Errorf("openNode target = %+v", n)
				}

				if !by["delete"].Destructive || by["logs"].Destructive {
					t.Error("only delete is destructive")
				}
			},
		},
		{
			name: "read-only role", pod: healthy, found: true,
			access:   podAccessRefusing("web", "execPod", "debugPod", "portForwardPod", "deletePod"),
			wantIDs:  []string{"logs", "events", "shell", "portForward", "yaml", "openOwner", "openNode", "pin", "share", "copyName", "delete"},
			disabled: []string{"shell", "portForward", "delete"},
			check: func(t *testing.T, by map[string]podAction) {
				if d := by["shell"].Denied; d.Resource != "execPod" || d.Namespace != "web" || d.Reason != "RBAC: no rule" {
					t.Errorf("shell denied = %+v; want exec's refusal first", d)
				}
			},
		},
		{
			name: "shell with debug only", pod: healthy, found: true, access: podAccessRefusing("web", "execPod"),
			wantIDs: []string{"logs", "events", "shell", "portForward", "yaml", "openOwner", "openNode", "pin", "share", "copyName", "delete"},
		},
		{
			name: "reviews failing", pod: healthy, found: true, access: unknown,
			wantIDs: []string{"logs", "events", "shell", "portForward", "yaml", "openOwner", "openNode", "pin", "share", "copyName", "delete"},
			check: func(t *testing.T, by map[string]podAction) {
				for _, id := range []string{"logs", "shell", "delete"} {
					if a := by[id]; !a.Enabled || !a.Unknown {
						t.Errorf("%s = %+v; want enabled and unknown", id, a)
					}
				}

				if by["pin"].Unknown {
					t.Error("pin asks nothing: never unknown")
				}
			},
		},
		{
			name: "restarted pod with AI", pod: restarted, found: true, client: podActionsClient{AI: true}, access: allowAll("web"),
			wantIDs: []string{"logs", "previousLogs", "events", "explain", "shell", "portForward", "yaml", "openOwner", "openNode", "pin", "share", "copyName", "delete"},
		},
		{
			name: "healthy pod with AI: nothing to explain", pod: healthy, found: true, client: podActionsClient{AI: true}, access: allowAll("web"),
			wantIDs: []string{"logs", "events", "shell", "portForward", "yaml", "openOwner", "openNode", "pin", "share", "copyName", "delete"},
		},
		{
			name: "no owner nor node", pod: bare, found: true, access: allowAll("web"),
			wantIDs: []string{"logs", "events", "shell", "portForward", "yaml", "pin", "share", "copyName", "delete"},
		},
		{
			name: "terminating", pod: terminating, found: true, access: allowAll("web"),
			wantIDs: []string{"logs", "events", "shell", "portForward", "yaml", "openOwner", "openNode", "pin", "share", "copyName", "delete"},
			check: func(t *testing.T, by map[string]podAction) {
				if d := by["delete"]; d.Enabled || d.Why != podWhyTerminating || d.Denied != nil {
					t.Errorf("delete = %+v; want disabled as terminating", d)
				}
			},
		},
		{
			name: "gone", found: false, client: podActionsClient{Platform: "android", AI: true}, flows: true, access: allowAll("web"),
			wantIDs: []string{"events", "pin", "share", "copyName"},
		},
		{
			name: "gone with a logs backend", found: false, client: podActionsClient{LogsBackend: true}, access: allowAll("web"),
			wantIDs: []string{"events", "logSearch", "pin", "share", "copyName"},
		},
		{
			name: "every client flag and a flow source", pod: healthy, found: true, flows: true,
			client: podActionsClient{Platform: "android", AI: true, LogsBackend: true}, access: allowAll("web"),
			wantIDs: []string{"logs", "events", "logSearch", "liveFlows", "shell", "portForward", "yaml", "openOwner", "openNode", "pin", "share", "copyName", "addToHome", "delete"},
		},
		{
			name: "iOS: no home screen shortcut", pod: healthy, found: true, client: podActionsClient{Platform: "ios"}, access: allowAll("web"),
			wantIDs: []string{"logs", "events", "shell", "portForward", "yaml", "openOwner", "openNode", "pin", "share", "copyName", "delete"},
		},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			l := buildPodActions("web", tc.pod.Name, podFactsOf(tc.pod, tc.found, tc.flows, tc.client), tc.access)

			if got := podActionIDsOf(l); !slices.Equal(got, tc.wantIDs) {
				t.Errorf("ids = %v\nwant %v", got, tc.wantIDs)
			}

			if l.Found != tc.found || (l.Pod != nil) != tc.found {
				t.Errorf("found = %v, pod = %v", l.Found, l.Pod)
			}

			by := podActionsByID(l)
			for _, a := range l.Actions {
				refused := slices.Contains(tc.disabled, a.ID)
				if refused && (a.Enabled || a.Denied == nil) {
					t.Errorf("%s = %+v; want disabled with denied", a.ID, a)
				}

				if !refused && a.Denied != nil {
					t.Errorf("%s denied %+v", a.ID, a.Denied)
				}

				if !refused && !a.Enabled && a.Why == "" {
					t.Errorf("%s disabled without a reason", a.ID)
				}
			}

			if tc.check != nil {
				tc.check(t, by)
			}
		})
	}
}

const podActionsTestPod = `{"metadata":{"name":"api-5d8f-x1","namespace":"web","ownerReferences":[{"kind":"ReplicaSet","name":"api-5d8f"}]},
"spec":{"nodeName":"node-1","containers":[{"name":"api","image":"example/api:1"}]},
"status":{"phase":"Running","containerStatuses":[{"name":"api","ready":true,"restartCount":2}]}}`

// podActionsAPI is a cluster with the test pod, no flow source, and a role refusing what
// refuse says; it counts the reviews asked.
func podActionsAPI(t *testing.T, refuse func(body string) bool) (*fakeKubeAPI, string, *atomic.Int32) {
	t.Helper()

	f := newFakeKubeAPI(t, map[string]string{
		"GET /api/v1/namespaces/web/pods/api-5d8f-x1": podActionsTestPod,
		"GET /api/v1/pods": `{"items":[]}`,
	})

	var reviews atomic.Int32

	f.mu.Lock()
	f.answerFunc = func(method, path, body string) (string, bool) {
		if method != http.MethodPost || path != ssarPath {
			return "", false
		}

		reviews.Add(1)

		if refuse(body) {
			return `{"status":{"allowed":false,"reason":"RBAC: no rule"}}`, true
		}

		return `{"status":{"allowed":true}}`, true
	}
	f.mu.Unlock()

	return f, f.kubeconfigFor(f.URL), &reviews
}

// podActionsDecoder decodes what KubePodActions returned, failing t on an error.
func podActionsDecoder(t *testing.T) func(string, error) podActionList {
	t.Helper()

	return func(out string, err error) podActionList {
		t.Helper()

		if err != nil {
			t.Fatal(err)
		}

		var l podActionList
		if err := json.Unmarshal([]byte(out), &l); err != nil {
			t.Fatal(err)
		}

		return l
	}
}

func (f *fakeKubeAPI) countRequests(method, path string) int {
	f.mu.Lock()
	defer f.mu.Unlock()

	n := 0

	for _, r := range f.requests {
		if r.method == method && r.path == path {
			n++
		}
	}

	return n
}

func TestKubePodActionsReadOnlyRole(t *testing.T) {
	// The view ClusterRole: reads, no exec, attach, port-forward nor delete.
	f, cfg, reviews := podActionsAPI(t, func(body string) bool {
		return !strings.Contains(body, `"verb":"get"`) && !strings.Contains(body, `"verb":"list"`)
	})

	l := podActionsDecoder(t)(KubePodActions(cfg, "admin@test", "", "web", "api-5d8f-x1", "", `{"platform":"ios"}`))

	if !l.Found || l.Pod == nil || l.Pod.Restarts != 2 {
		t.Fatalf("pod = %+v, found %v", l.Pod, l.Found)
	}

	want := []string{"logs", "previousLogs", "events", "shell", "portForward", "yaml", "openOwner", "openNode", "pin", "share", "copyName", "delete"}
	if got := podActionIDsOf(l); !slices.Equal(got, want) {
		t.Errorf("ids = %v\nwant %v", got, want)
	}

	by := podActionsByID(l)
	for _, id := range []string{"shell", "portForward", "delete"} {
		if a := by[id]; a.Enabled || a.Denied == nil || a.Denied.Namespace != "web" {
			t.Errorf("%s = %+v; want refused in web", id, a)
		}
	}

	if d := by["shell"].Denied; d.Verb != "create" || d.Resource != "pods/exec" {
		t.Errorf("shell denied %+v; want create pods/exec", d)
	}

	for _, id := range []string{"logs", "previousLogs", "events", "yaml"} {
		if a := by[id]; !a.Enabled || a.Unknown {
			t.Errorf("%s = %+v; want enabled", id, a)
		}
	}

	// A second call (another pod of the namespace, given by the app) asks nothing again.
	asked, flowReads := reviews.Load(), f.countRequests(http.MethodGet, "/api/v1/pods")
	given := `{"namespace":"web","name":"db-0","status":"Running","healthy":true,"owner":"StatefulSet/db","node":"node-2","extra":"ignored"}`

	l = podActionsDecoder(t)(KubePodActions(cfg, "admin@test", "", "web", "db-0", given, ""))

	if reviews.Load() != asked || f.countRequests(http.MethodGet, "/api/v1/pods") != flowReads {
		t.Errorf("asked again: %d then %d reviews, %d then %d flow reads", asked, reviews.Load(), flowReads, f.countRequests(http.MethodGet, "/api/v1/pods"))
	}

	if f.countRequests(http.MethodGet, "/api/v1/namespaces/web/pods/db-0") != 0 {
		t.Error("a given pod was read again")
	}

	if o := podActionsByID(l)["openOwner"].Target; o == nil || o.Kind != "StatefulSet" || o.Name != "db" {
		t.Errorf("owner = %+v", o)
	}
}

func TestKubePodActionsFullRole(t *testing.T) {
	_, cfg, _ := podActionsAPI(t, func(string) bool { return false })

	l := podActionsDecoder(t)(KubePodActions(cfg, "admin@test", "", "web", "api-5d8f-x1", "", `{"platform":"android","ai":true,"logsBackend":true}`))

	for _, a := range l.Actions {
		if !a.Enabled || a.Denied != nil || a.Unknown {
			t.Errorf("%s = %+v; want enabled", a.ID, a)
		}
	}

	by := podActionsByID(l)
	if _, ok := by["liveFlows"]; ok {
		t.Error("live flows listed without a flow source")
	}

	for _, id := range []string{"explain", "logSearch", "addToHome"} {
		if _, ok := by[id]; !ok {
			t.Errorf("%s not listed", id)
		}
	}
}

func TestKubePodActionsPodGone(t *testing.T) {
	_, cfg, _ := podActionsAPI(t, func(string) bool { return false })

	l := podActionsDecoder(t)(KubePodActions(cfg, "admin@test", "", "web", "gone-1", "", ""))

	if l.Found || l.Pod != nil {
		t.Errorf("found %v, pod %+v", l.Found, l.Pod)
	}

	if got := podActionIDsOf(l); !slices.Equal(got, []string{"events", "pin", "share", "copyName"}) {
		t.Errorf("ids = %v", got)
	}
}

func TestKubePodActionsReviewsFailing(t *testing.T) {
	// Every review answers 404, and no flow source can be read: offered, unknown, no flows.
	f := newFakeKubeAPI(t, map[string]string{"GET /api/v1/namespaces/web/pods/api-5d8f-x1": podActionsTestPod})

	l := podActionsDecoder(t)(KubePodActions(f.kubeconfigFor(f.URL), "admin@test", "", "web", "api-5d8f-x1", "", ""))

	by := podActionsByID(l)
	for _, id := range []string{"logs", "shell", "portForward", "yaml", "delete"} {
		if a := by[id]; !a.Enabled || !a.Unknown {
			t.Errorf("%s = %+v; want enabled and unknown", id, a)
		}
	}

	if _, ok := by["liveFlows"]; ok {
		t.Error("live flows listed after a failed read")
	}
}

func TestKubePodActionsBadInput(t *testing.T) {
	demo, err := DemoConfig()
	if err != nil {
		t.Fatal(err)
	}

	if _, err := KubePodActions(demo, "Demo cluster", "", "demo", "postgres-0", "", "{"); err == nil {
		t.Error("a broken client was accepted")
	}

	if _, err := KubePodActions(demo, "Demo cluster", "", "demo", "postgres-0", "[", ""); err == nil {
		t.Error("a broken pod was accepted")
	}

	if _, err := KubePodActions(demo, "Demo cluster", "", "", "postgres-0", "", ""); err == nil {
		t.Error("no namespace was accepted")
	}
}

func TestKubePodActionsDemoEnablesAll(t *testing.T) {
	demo, err := DemoConfig()
	if err != nil {
		t.Fatal(err)
	}

	l := podActionsDecoder(t)(KubePodActions(demo, "Demo cluster", "", "demo", "worker-6f4b8-uvwxy", "", `{"platform":"android"}`))

	if !l.Found {
		t.Fatal("demo pod not found")
	}

	by := podActionsByID(l)
	for _, id := range []string{"previousLogs", "liveFlows", "shell", "delete", "addToHome"} {
		if a, ok := by[id]; !ok || !a.Enabled {
			t.Errorf("%s = %+v (listed %v); want enabled", id, a, ok)
		}
	}
}

func TestTTLCacheFetchesOnceAtATime(t *testing.T) {
	cache := newTTLCache[int](time.Minute, nil)
	release := make(chan struct{})

	var (
		fetches atomic.Int32
		wg      sync.WaitGroup
		started sync.WaitGroup
	)

	results := make([]int, 5)

	started.Add(1)

	wg.Go(func() {
		results[0], _ = cache.get("ns", func() (int, error) {
			started.Done()
			fetches.Add(1)
			<-release

			return 7, nil
		})
	})

	started.Wait()

	for i := 1; i < len(results); i++ {
		wg.Go(func() {
			results[i], _ = cache.get("ns", func() (int, error) {
				fetches.Add(1)

				return 0, nil
			})
		})
	}

	// Let the waiters reach the fetch in flight before it answers.
	time.Sleep(20 * time.Millisecond)
	close(release)
	wg.Wait()

	if n := fetches.Load(); n != 1 {
		t.Errorf("fetched %d times, want 1", n)
	}

	for i, r := range results {
		if r != 7 {
			t.Errorf("caller %d got %d", i, r)
		}
	}
}

func TestTTLCacheKeepsNoFailure(t *testing.T) {
	cache := newTTLCache[bool](time.Minute, nil)
	calls := 0
	read := func(fail bool) (bool, error) {
		return cache.get("k", func() (bool, error) {
			calls++
			if fail {
				return true, context.DeadlineExceeded
			}

			return true, nil
		})
	}

	if v, err := read(true); err == nil || v {
		t.Errorf("failed read = %v, %v; want false and the error", v, err)
	}

	if v, err := read(false); err != nil || !v {
		t.Errorf("read = %v, %v", v, err)
	}

	_, _ = read(false)

	if calls != 2 {
		t.Errorf("fetched %d times, want 2", calls)
	}
}
