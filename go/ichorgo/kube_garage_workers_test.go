package ichorgo

import (
	"context"
	"encoding/json"
	"slices"
	"testing"
)

func TestGarageWorkerKind(t *testing.T) {
	cases := map[string][2]string{
		"block_ref Merkle":             {"block_ref", "merkle"},
		"bucket_object_counter sync":   {"bucket_object_counter", "sync"},
		"object GC":                    {"object", "gc"},
		"k2v_index_counter_v2 queue":   {"k2v_index_counter_v2", "queue"},
		"Block resync worker #3":       {"", "resync"},
		"Block scrub worker":           {"", "scrub"},
		"object lifecycle worker":      {"", "lifecycle"},
		"Block refcount repair worker": {"", "repair"},
		"Something new":                {"", "other"},
	}

	for name, want := range cases {
		if table, kind := garageWorkerKind(name); table != want[0] || kind != want[1] {
			t.Errorf("%q: got %q %q, want %q %q", name, table, kind, want[0], want[1])
		}
	}
}

func TestGarageWorkerStateTaggings(t *testing.T) {
	cases := map[string]struct {
		state    string
		throttle float64
	}{
		`"idle"`: {"idle", 0},
		`"Busy"`: {"busy", 0},
		`{"name":"throttled","durationSecs":1.5}`: {"throttled", 1.5},
		`{"throttled":{"durationSecs":2}}`:        {"throttled", 2},
		`{"name":"done"}`:                         {"done", 0},
		`"sleeping"`:                              {"unknown", 0},
		`null`:                                    {"unknown", 0},
		``:                                        {"unknown", 0},
		`{"throttled":{"durationSecs":2},"x":null}`: {"unknown", 0},
	}

	for raw, want := range cases {
		if state, throttle := garageWorkerState(json.RawMessage(raw)); state != want.state || throttle != want.throttle {
			t.Errorf("%s: got %q %v, want %q %v", raw, state, throttle, want.state, want.throttle)
		}
	}
}

func TestReadGarageWorkers(t *testing.T) {
	list := `{"success":{"` + nodeA + `":[
		{"id":1,"name":"Block resync worker #1","state":"idle","errors":0,"consecutiveErrors":0,"tranquility":2,"queueLength":640,"persistentErrors":0,"freeform":[]},
		{"id":46,"name":"block_ref Merkle","state":"busy","errors":2521,"consecutiveErrors":8,"lastError":{"message":"Timeout ","secsAgo":15},"queueLength":272652,"freeform":[]},
		{"id":28,"name":"object GC","state":"idle","queueLength":482572},
		{"id":26,"name":"object Merkle","state":"busy","queueLength":281,"progress":"12%"}
	]},"error":{}}`

	f := &fakeGarageAPI{t: t, answers: map[string]string{"ListWorkers " + nodeA: list}}

	node, err := readGarageWorkers(context.Background(), f.run, testGarageTarget, nodeA)
	if err != nil {
		t.Fatal(err)
	}

	// Only the opened node is asked.
	if got := f.called("ListWorkers"); len(got) != 1 || got[0] != "ListWorkers "+nodeA+" {}" {
		t.Errorf("calls %v", got)
	}

	if node.ID != nodeA || node.Error != "" {
		t.Fatalf("node %+v", node)
	}

	var order []int64
	for _, w := range node.Workers {
		order = append(order, w.ID)
	}

	// Failing first, then busy, then the rest by ID.
	if want := []int64{46, 26, 1, 28}; !slices.Equal(order, want) {
		t.Errorf("order %v, want %v", order, want)
	}

	merkle := node.Workers[0]
	if merkle.Table != "block_ref" || merkle.Kind != "merkle" || merkle.Queue != 272652 || merkle.ConsecutiveErrors != 8 ||
		merkle.LastError != "Timeout" || merkle.LastErrorSecs != 15 || merkle.Tranquility != -1 {
		t.Errorf("merkle %+v", merkle)
	}

	gc := node.Workers[3]
	if gc.PersistentErrors != -1 || gc.LastErrorSecs != -1 || gc.Freeform == nil || gc.Errors != 0 {
		t.Errorf("absent counters %+v", gc)
	}

	if node.Workers[1].Progress != "12%" {
		t.Errorf("progress %+v", node.Workers[1])
	}
}

func TestReadGarageWorkersNodeAway(t *testing.T) {
	f := &fakeGarageAPI{t: t, answers: map[string]string{
		"ListWorkers " + nodeB: `{"success":{},"error":{"` + nodeB + `":"Network error: Not connected"}}`,
	}}

	node, err := readGarageWorkers(context.Background(), f.run, testGarageTarget, nodeB)
	if err != nil || node.Error == "" || node.Workers == nil || len(node.Workers) != 0 {
		t.Errorf("away node %+v %v", node, err)
	}
}

func TestKubeGarageWorkersValidatesAndDemo(t *testing.T) {
	demo, err := DemoConfig()
	if err != nil {
		t.Fatal(err)
	}

	if _, err := KubeGarageWorkers(demo, "", "", "garage", "garage-4kq7z", "*"); err == nil {
		t.Error("every node asked at once")
	}

	out, err := KubeGarageWorkers(demo, "", "", "garage", "garage-4kq7z", "1b7e44c9a2f03d58")
	if err != nil {
		t.Fatal(err)
	}

	var node garageWorkerNode
	if err := json.Unmarshal([]byte(out), &node); err != nil || len(node.Workers) == 0 || node.Workers[0].ConsecutiveErrors != 239 {
		t.Fatalf("demo %v %s", err, out)
	}
}
