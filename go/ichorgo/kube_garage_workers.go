package ichorgo

import (
	"cmp"
	"context"
	"encoding/json"
	"fmt"
	"regexp"
	"slices"
	"strings"
)

// garageWorkerNode is one Garage node's background workers, as `garage worker list` shows
// them. The app asks for it when a node is opened, never on a refresh.
type garageWorkerNode struct {
	ID      string         `json:"id"`
	Error   string         `json:"error"` // the node did not answer
	Workers []garageWorker `json:"workers"`
}

// garageWorker is one background worker. Counters Garage leaves out are -1.
type garageWorker struct {
	ID                int64    `json:"id"`
	Name              string   `json:"name"`
	Table             string   `json:"table"` // the metadata table of a table worker, "" otherwise
	Kind              string   `json:"kind"`  // merkle|sync|gc|queue|resync|scrub|lifecycle|repair|other
	State             string   `json:"state"` // busy|throttled|idle|done|unknown
	ThrottleSecs      float64  `json:"throttleSecs"`
	Errors            int64    `json:"errors"`
	ConsecutiveErrors int64    `json:"consecutiveErrors"`
	LastError         string   `json:"lastError"`
	LastErrorSecs     int64    `json:"lastErrorSecs"`
	Tranquility       int64    `json:"tranquility"`
	Queue             int64    `json:"queue"`
	PersistentErrors  int64    `json:"persistentErrors"`
	Progress          string   `json:"progress"`
	Freeform          []string `json:"freeform"`
}

// garageWorkerInfo is one entry of ListWorkers. Every field is optional: what a release
// leaves out, or renames, reads as unknown rather than failing the whole list.
type garageWorkerInfo struct {
	ID                int64           `json:"id"`
	Name              string          `json:"name"`
	State             json.RawMessage `json:"state"`
	Errors            *int64          `json:"errors"`
	ConsecutiveErrors *int64          `json:"consecutiveErrors"`
	LastError         *struct {
		Message string `json:"message"`
		SecsAgo *int64 `json:"secsAgo"`
	} `json:"lastError"`
	Tranquility      *int64   `json:"tranquility"`
	Progress         *string  `json:"progress"`
	QueueLength      *int64   `json:"queueLength"`
	PersistentErrors *int64   `json:"persistentErrors"`
	Freeform         []string `json:"freeform"`
}

func (w garageWorkerInfo) worker() garageWorker {
	table, kind := garageWorkerKind(w.Name)
	state, throttle := garageWorkerState(w.State)

	out := garageWorker{
		ID: w.ID, Name: w.Name, Table: table, Kind: kind, State: state, ThrottleSecs: throttle,
		Errors: max(garageCount(w.Errors), 0), ConsecutiveErrors: max(garageCount(w.ConsecutiveErrors), 0),
		LastErrorSecs: garageUnread, Tranquility: garageCount(w.Tranquility), Queue: garageCount(w.QueueLength),
		PersistentErrors: garageCount(w.PersistentErrors), Freeform: w.Freeform,
	}

	if w.LastError != nil {
		out.LastError, out.LastErrorSecs = strings.TrimSpace(w.LastError.Message), garageCount(w.LastError.SecsAgo)
	}

	if w.Progress != nil {
		out.Progress = *w.Progress
	}

	if out.Freeform == nil {
		out.Freeform = []string{}
	}

	return out
}

var garageTableName = regexp.MustCompile(`^[a-z0-9_]+$`)

// garageTableWorkerKinds: each metadata table runs these four, named "<table> <suffix>".
var garageTableWorkerKinds = map[string]string{"merkle": "merkle", "sync": "sync", "gc": "gc", "queue": "queue"}

// garageWorkerKind sorts a worker by its name: Garage gives no type, only names such as
// "block_ref Merkle", "Block resync worker #3" or "object lifecycle worker".
func garageWorkerKind(name string) (table, kind string) {
	lower := strings.ToLower(strings.TrimSpace(name))

	if prefix, suffix, ok := strings.Cut(lower, " "); ok && garageTableName.MatchString(prefix) {
		if k, ok := garageTableWorkerKinds[suffix]; ok {
			return prefix, k
		}
	}

	for _, k := range []string{"resync", "scrub", "lifecycle", "repair"} {
		if strings.Contains(lower, k) {
			return "", k
		}
	}

	return "", "other"
}

var garageWorkerStates = map[string]bool{"busy": true, "throttled": true, "idle": true, "done": true}

// garageWorkerState reads the state however it is tagged: "idle", {"name": "throttled",
// "durationSecs": 1.5}, or {"throttled": {"durationSecs": 1.5}}.
func garageWorkerState(raw json.RawMessage) (string, float64) {
	type throttle struct {
		DurationSecs float64 `json:"durationSecs"`
	}

	var (
		name     string
		duration float64
		plain    string
		tagged   struct {
			Name string `json:"name"`
			throttle
		}
		external map[string]throttle
	)

	switch {
	case json.Unmarshal(raw, &plain) == nil:
		name = plain
	case json.Unmarshal(raw, &tagged) == nil && tagged.Name != "":
		name, duration = tagged.Name, tagged.DurationSecs
	case json.Unmarshal(raw, &external) == nil && len(external) == 1:
		for k, v := range external {
			name, duration = k, v.DurationSecs
		}
	}

	name = strings.ToLower(name)
	if !garageWorkerStates[name] {
		return "unknown", 0
	}

	return name, duration
}

// readGarageWorkers lists one node's workers, the failing ones first, then the busy ones.
// Only that node is asked: the list is long (about sixty workers).
func readGarageWorkers(ctx context.Context, run execFunc, t garageTarget, garageNode string) (garageWorkerNode, error) {
	list, err := garageCall[[]garageWorkerInfo](ctx, run, t, "ListWorkers", garageNode, map[string]bool{})
	if err != nil {
		return garageWorkerNode{}, err
	}

	out := garageWorkerNode{ID: garageNode, Workers: []garageWorker{}}

	// The answer is keyed by the node's full ID.
	for id, infos := range list.Success {
		out.ID = id
		for _, w := range infos {
			out.Workers = append(out.Workers, w.worker())
		}
	}

	for id, msg := range list.Error {
		out.ID, out.Error = id, msg
	}

	slices.SortFunc(out.Workers, compareGarageWorkers)

	return out, nil
}

func compareGarageWorkers(a, b garageWorker) int {
	rank := func(w garageWorker) int {
		switch {
		case w.ConsecutiveErrors > 0:
			return 0
		case w.State == "busy" || w.State == "throttled":
			return 1
		default:
			return 2
		}
	}

	return cmp.Or(cmp.Compare(rank(a), rank(b)), cmp.Compare(a.ID, b.ID))
}

// KubeGarageWorkers lists the background workers of one node of a Garage cluster: state,
// queue, errors and last error (read-only). namespace and pod name a ready Garage pod (the
// instance's "pod"), garageNode the node's ID. kubeServer: see KubePods. Answers a
// garageWorkerNode.
func KubeGarageWorkers(configYAML, contextName, kubeServer, namespace, pod, garageNode string) (out string, err error) {
	defer maskResult(&out, &err)

	contextName = unmaskContext(configYAML, contextName)
	namespace, pod = privacy.reveal(strings.TrimSpace(namespace)), privacy.reveal(strings.TrimSpace(pod))
	garageNode = strings.TrimSpace(garageNode)

	if err := validateKubeName("pod", namespace, pod); err != nil {
		return "", err
	}

	if !garageNodeIDPattern.MatchString(garageNode) {
		return "", fmt.Errorf("invalid Garage node ID %q", garageNode)
	}

	if isDemoContext(configYAML, contextName) {
		return toJSON(demoGarageWorkers(garageNode))
	}

	node, err := withGarage(kubeTarget{configYAML, contextName, kubeServer}, namespace, pod,
		func(ctx context.Context, run execFunc, t garageTarget) (garageWorkerNode, error) {
			return readGarageWorkers(ctx, run, t, garageNode)
		})
	if err != nil {
		return "", err
	}

	return toJSON(node)
}
