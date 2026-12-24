package netmap

import (
	"encoding/json"
	"strconv"
	"strings"
	"testing"

	"github.com/cyrinux/ichor/go/kube"
)

func decode[T any](t *testing.T, js string) T {
	t.Helper()

	var out T
	if err := json.Unmarshal([]byte(js), &out); err != nil {
		t.Fatal(err)
	}

	return out
}

func pod(ns, name, app, node, status string, healthy bool) Pod {
	return Pod{Pod: kube.Pod{Namespace: ns, Name: name, Node: node, Status: status, Healthy: healthy, Ready: 1, Containers: 1}, Labels: map[string]string{"app": app}}
}

func box(t *testing.T, m Map, id string) Node {
	t.Helper()

	for _, n := range m.Nodes {
		if n.ID == id {
			return n
		}
	}

	t.Fatalf("no box %s in %+v", id, m.Nodes)

	return Node{}
}

func TestPodHealth(t *testing.T) {
	cases := map[string]string{
		"Running": kube.HealthWarning, "Pending": kube.HealthWarning, "Init:0/1": kube.HealthWarning, "Completed": kube.HealthIdle,
		"CrashLoopBackOff": kube.HealthCritical, "ImagePullBackOff": kube.HealthCritical, "Init:CrashLoopBackOff": kube.HealthCritical, "Error": kube.HealthCritical,
	}

	for status, want := range cases {
		if got := PodHealth(kube.Pod{Status: status}); got != want {
			t.Errorf("%s: %s, want %s", status, got, want)
		}
	}

	if PodHealth(kube.Pod{Status: "Running", Healthy: true}) != kube.HealthOK {
		t.Error("healthy pod")
	}
}

// One entry layer in front: a host → the Service → two pods on two nodes, one of them down.
func TestBackendHealthAndRootCause(t *testing.T) {
	g := NewGraph(1)
	svc := decode[Service](t, `{"metadata":{"name":"web","namespace":"shop"},"spec":{"selector":{"app":"web"},"ports":[{"port":80,"targetPort":8080}]}}`)
	pods := []Pod{
		pod("shop", "web-a", "web", "node-1", "Running", true),
		pod("shop", "web-b", "web", "node-2", "Running", true),
		pod("shop", "other", "db", "node-1", "Running", true),   // not selected
		pod("other", "web-c", "web", "node-1", "Running", true), // another namespace
	}

	sid := AddBackend(g, svc, pods)
	if sid != ServiceID("shop", "web") {
		t.Fatalf("service id %s", sid)
	}

	host := g.Add(Node{ID: "host/web", Layer: 0, Kind: "Host", Name: "web.example"})
	g.Link(host, sid)

	nodes := []NodeObject{
		decode[NodeObject](t, `{"metadata":{"name":"node-1"},"status":{"conditions":[{"type":"Ready","status":"True"}]}}`),
		decode[NodeObject](t, `{"metadata":{"name":"node-2"},"status":{"conditions":[{"type":"Ready","status":"False"}]}}`),
	}
	m := Finish(g, nodes)

	if len(m.Nodes) != 6 {
		t.Fatalf("boxes: %+v", m.Nodes)
	}

	if n := box(t, m, "node/node-2"); n.Health != kube.HealthCritical || n.Detail != "NotReady" || n.Layer != 3 {
		t.Errorf("node-2: %+v", n)
	}

	// The pods are ready (their node's state is its own box), so the Service and the host are ok.
	if h := box(t, m, sid).Health; h != kube.HealthOK {
		t.Errorf("service: %s", h)
	}

	if h := box(t, m, "host/web").Health; h != kube.HealthOK {
		t.Errorf("host: %s", h)
	}

	if m.Problem == nil || m.Problem.Kind != KindNode || m.Problem.Name != "node-2" {
		t.Errorf("problem: %+v", m.Problem)
	}

	for _, e := range m.Edges {
		if e.Health != box(t, m, e.To).Health {
			t.Errorf("edge %s→%s carries %s", e.From, e.To, e.Health)
		}
	}
}

// A Service without a selector is idle; with front layers, a broken entry box is never the
// root cause, but a Service of a map without front layers is.
func TestRootCauseSkipsEntryPoints(t *testing.T) {
	g := NewGraph(1)
	g.Add(Node{ID: "host/lost", Layer: 0, Kind: "Host"}) // nothing behind it: critical

	if m := Finish(g, nil); box(t, m, "host/lost").Health != kube.HealthCritical || m.Problem != nil {
		t.Errorf("entry box: %+v", m)
	}

	g = NewGraph(0)
	sid := AddBackend(g, decode[Service](t, `{"metadata":{"name":"web","namespace":"shop"},"spec":{"selector":{"app":"web"}}}`), nil)

	if m := Finish(g, nil); m.Problem == nil || m.Problem.Kind != KindService || box(t, m, sid).Layer != 0 {
		t.Errorf("no front layers: %+v", m)
	}

	g = NewGraph(0)
	sid = AddBackend(g, decode[Service](t, `{"metadata":{"name":"ext","namespace":"shop"},"spec":{"type":"ExternalName"}}`), nil)

	if m := Finish(g, nil); box(t, m, sid).Health != kube.HealthIdle || m.Problem != nil {
		t.Errorf("selectorless Service: %+v", m)
	}
}

func TestGraphAddsOnce(t *testing.T) {
	g := NewGraph(0)
	g.Add(Node{ID: "a"})
	g.Add(Node{ID: "a", Managed: true})
	g.Add(Node{ID: "b"})
	g.Link("a", "b")
	g.Link("a", "b")
	g.Link("a", "")

	m := Finish(g, nil)
	if len(m.Nodes) != 2 || len(m.Edges) != 1 || !box(t, m, "a").Managed {
		t.Errorf("%+v", m)
	}

	if g.Node("missing") != nil {
		t.Error("missing box found")
	}
}

func TestServiceAndPodDetail(t *testing.T) {
	svc := decode[Service](t, `{"spec":{"type":"NodePort","clusterIP":"10.96.0.12","ports":[{"port":80,"targetPort":8080,"nodePort":30080},{"port":443,"targetPort":"https"},{"port":53,"targetPort":53}]}}`)
	if got, want := ServiceDetail(svc), "NodePort 10.96.0.12 · 80→8080 (node 30080), 443→https, 53"; got != want {
		t.Errorf("service: %q, want %q", got, want)
	}

	headless := decode[Service](t, `{"spec":{"clusterIP":"None"}}`)
	if got := ServiceDetail(headless); got != "ClusterIP headless" {
		t.Errorf("headless: %q", got)
	}

	if got := PodDetail(kube.Pod{Status: "Running", Ready: 1, Containers: 2}); got != "Running · 1/2 ready" {
		t.Errorf("pod: %q", got)
	}

	if got := PodDetail(kube.Pod{Status: "CrashLoopBackOff", Restarts: 3}); !strings.HasSuffix(got, "3 restarts") {
		t.Errorf("pod: %q", got)
	}
}

// frontOf is the health a Service, and a host in front of it, take from its pods'.
func frontOf(t *testing.T, statuses ...string) (service, host string) {
	t.Helper()

	g := NewGraph(1)
	svc := decode[Service](t, `{"metadata":{"name":"web","namespace":"shop"},"spec":{"selector":{"app":"web"}}}`)

	var pods []Pod
	for i, status := range statuses {
		pods = append(pods, pod("shop", "web-"+strconv.Itoa(i), "web", "", status, status == "Running"))
	}

	sid := AddBackend(g, svc, pods)
	g.Link(g.Add(Node{ID: "host/web", Kind: "Host"}), sid)
	m := Finish(g, nil)

	for i := range statuses {
		if n := box(t, m, "pod/shop/web-"+strconv.Itoa(i)); n.Layer != 2 {
			t.Errorf("a pod is drawn behind its Service, not in layer %d", n.Layer)
		}
	}

	return box(t, m, sid).Health, box(t, m, "host/web").Health
}

func TestFrontHealth(t *testing.T) {
	cases := []struct {
		statuses      []string
		service, host string
	}{
		{[]string{"Running", "Running"}, kube.HealthOK, kube.HealthOK},
		{[]string{"Running", "Error"}, kube.HealthWarning, kube.HealthWarning},
		{[]string{"Error", "Error"}, kube.HealthCritical, kube.HealthCritical},
		{[]string{"Pending"}, kube.HealthCritical, kube.HealthCritical},
		{[]string{"Completed", "Running"}, kube.HealthOK, kube.HealthOK}, // a finished pod is no fault
		{[]string{"Completed", "Error"}, kube.HealthWarning, kube.HealthWarning},
	}

	for _, c := range cases {
		if service, host := frontOf(t, c.statuses...); service != c.service || host != c.host {
			t.Errorf("%v: service %s, host %s, want %s, %s", c.statuses, service, host, c.service, c.host)
		}
	}
}

// A box in front serves as long as one path works, whatever the order; an idle target (a
// Service without a selector) is no fault.
func TestEntryPointTakesItsBestTarget(t *testing.T) {
	for _, order := range [][]string{{"good", "bad"}, {"bad", "good"}} {
		g := NewGraph(1)
		host := g.Add(Node{ID: "host", Kind: "Host"})

		for _, name := range order {
			g.Link(host, g.Add(Node{ID: name, Kind: KindService, Layer: 1, Health: map[string]string{"good": kube.HealthOK, "bad": kube.HealthCritical}[name]}))
		}

		if h := box(t, Finish(g, nil), "host").Health; h != kube.HealthOK {
			t.Errorf("%v: %s", order, h)
		}
	}

	g := NewGraph(1)
	g.Link(g.Add(Node{ID: "host", Kind: "Host"}), g.Add(Node{ID: "ext", Kind: KindService, Layer: 1, Health: kube.HealthIdle}))

	if h := box(t, Finish(g, nil), "host").Health; h != kube.HealthOK {
		t.Errorf("idle target: %s", h)
	}
}

func TestNodeStates(t *testing.T) {
	g := NewGraph(0)
	for _, name := range []string{"ready", "cordoned", "pressure"} {
		g.Add(Node{ID: name, Kind: KindNode, Name: name, Layer: 2})
	}

	m := Finish(g, []NodeObject{
		decode[NodeObject](t, `{"metadata":{"name":"ready"},"status":{"conditions":[{"type":"Ready","status":"True"}]}}`),
		decode[NodeObject](t, `{"metadata":{"name":"cordoned"},"spec":{"unschedulable":true},"status":{"conditions":[{"type":"Ready","status":"True"}]}}`),
		decode[NodeObject](t, `{"metadata":{"name":"pressure"},"status":{"conditions":[{"type":"DiskPressure","status":"False"}]}}`),
	})

	for name, want := range map[string][2]string{"ready": {kube.HealthOK, ""}, "cordoned": {kube.HealthWarning, "SchedulingDisabled"}, "pressure": {kube.HealthOK, ""}} {
		if n := box(t, m, name); n.Health != want[0] || n.Detail != want[1] {
			t.Errorf("%s: %s %q, want %q", name, n.Health, n.Detail, want)
		}
	}
}

// The boxes come by layer, the worst first, then by namespace and name; the edges follow
// them. The root cause is the deepest of the worst, the first of its layer.
func TestMapOrderAndDeepestCause(t *testing.T) {
	g := NewGraph(0)
	add := func(id string, layer int, ns, name, health string) {
		g.Add(Node{ID: id, Layer: layer, Kind: "Box", Namespace: ns, Name: name, Health: health})
	}

	add("p3", 1, "b", "a", kube.HealthOK)
	add("p2", 1, "a", "z", kube.HealthOK)
	add("p1", 1, "z", "z", kube.HealthCritical)
	add("p0", 1, "a", "a", kube.HealthCritical)
	add("s1", 0, "a", "b", kube.HealthOK)
	add("s0", 0, "y", "y", kube.HealthCritical)

	for _, e := range [][2]string{{"s1", "p3"}, {"s1", "p0"}, {"s0", "p2"}, {"s0", "p1"}} {
		g.Link(e[0], e[1])
	}

	m := Finish(g, nil)

	var boxes, edges []string
	for _, n := range m.Nodes {
		boxes = append(boxes, n.ID)
	}

	for _, e := range m.Edges {
		edges = append(edges, e.From+e.To)
	}

	if got, want := strings.Join(boxes, " "), "s0 s1 p0 p1 p2 p3"; got != want {
		t.Errorf("boxes %s, want %s", got, want)
	}

	if got, want := strings.Join(edges, " "), "s0p1 s0p2 s1p0 s1p3"; got != want {
		t.Errorf("edges %s, want %s", got, want)
	}

	// The cause is picked before the sort: the first critical box of the deepest layer added.
	if m.Problem == nil || m.Problem.Namespace != "z" || m.Problem.Name != "z" {
		t.Errorf("problem: %+v", m.Problem)
	}
}

func TestPodDetailBoundaries(t *testing.T) {
	for want, p := range map[string]kube.Pod{
		"Running":              {Status: "Running", Ready: 2, Containers: 2},
		"Running · 4 restarts": {Status: "Running", Ready: 1, Containers: 1, Restarts: 4},
		"Pending":              {Status: "Pending", Ready: 0, Containers: 1},
	} {
		if got := PodDetail(p); got != want {
			t.Errorf("%q, want %q", got, want)
		}
	}

	svc := decode[Service](t, `{"spec":{"ports":[{"port":80,"targetPort":0},{"port":81}]}}`)
	if got, want := ServiceDetail(svc), "ClusterIP · 80, 81"; got != want {
		t.Errorf("no target port: %q, want %q", got, want)
	}

	if got := PodHealth(kube.Pod{Status: "Init:ErrImagePull"}); got != kube.HealthCritical {
		t.Errorf("init image pull error: %s", got)
	}
}
