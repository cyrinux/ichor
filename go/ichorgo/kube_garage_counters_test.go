package ichorgo

import (
	"context"
	"encoding/json"
	"errors"
	"slices"
	"testing"
)

// The text of LocalGetNodeStatistics in v2.0 to v2.2, the only field those releases answer with.
const garageFreeformV2 = `Node ID:                aa
Garage version:         v2.1.0

Table stats:
  Table      Items  MklItems  MklTodo  InsQueue  GcTodo
  bucket_v2  35     39        1        2         3
  object     9000   9100      400      50        6

Block manager stats:
  number of RC entries:       291 (~= number of blocks)
  resync queue length:        12345
  blocks with resync errors:  7
`

// `garage stats -a` of v1.x: no json-api, no InsQueue column.
const garageStatsTextV1 = `
======================
Stats for node aa:

Garage version: v1.3.0 [features: k2v, lmdb]
Rust compiler version: 1.80.0

Database engine: LMDB (using Heed crate)

Table stats:
  Table      Items  MklItems  MklTodo  GcTodo
  bucket_v2  35     39        1        3
  object     NC     NC        400      6

Block manager stats:
  number of RC entries (~= number of blocks): 291
  resync queue length: 100
  blocks with resync errors: 0


======================
Stats for node bb:
Network error: Not connected: bb

======================
Cluster statistics:

Storage nodes:
  ID  Hostname  Zone  Capacity  Part.  DataAvail  MetaAvail
`

func TestGarageCounters(t *testing.T) {
	freeform, _ := json.Marshal(garageFreeformV2)

	cases := map[string]struct {
		json string
		want garageCounters
	}{
		"v2.1 text only":    {`{"freeform":` + string(freeform) + `}`, garageCounters{12345, 7, 462, false}},
		"structured at 0":   {`{"freeform":"","blockManagerStats":{"resyncQueueLen":0,"resyncErrors":0},"tableStats":[{"insertQueueLen":0,"merkleQueueLen":0,"gcQueueLen":0}]}`, garageCounters{0, 0, 0, false}},
		"structured wins":   {`{"freeform":` + string(freeform) + `,"blockManagerStats":{"resyncQueueLen":1,"resyncErrors":2}}`, garageCounters{1, 2, 462, false}},
		"nothing known":     {`{"somethingNew":{"queue":5}}`, unreadGarageCounters()},
		"renamed fields":    {`{"blockManagerStats":{"queue":5,"resyncErrors":3},"tableStats":[{"insertQueueLen":1,"merkleLen":4,"gcQueueLen":1}]}`, garageCounters{-1, 3, -1, false}},
		"empty table stats": {`{"tableStats":[]}`, unreadGarageCounters()},
		"text without a value": {
			`{"freeform":"Table stats:\n  Table  MklTodo  InsQueue  GcTodo\n  object  NC  1  2\n  key  1  1  2\n\nBlock manager stats:\n  resync queue length: NC\n"}`,
			unreadGarageCounters(),
		},
	}

	for name, c := range cases {
		t.Run(name, func(t *testing.T) {
			var s garageNodeStats
			if err := json.Unmarshal([]byte(c.json), &s); err != nil {
				t.Fatal(err)
			}

			if got := s.counters(); got != c.want {
				t.Errorf("got %+v, want %+v", got, c.want)
			}
		})
	}
}

// garageAnswers runs a two-node cluster, both up, with the given node and statistics JSON.
func garageAnswers(t *testing.T, nodeExtra, stats string) garageInstance {
	t.Helper()

	run := func(_ context.Context, _, _, _ string, argv []string) ([]byte, []byte, error) {
		switch {
		case slices.Equal(argv, garageCommands.health):
			return []byte(`{"status":"healthy","storageNodes":2,"storageNodesUp":2,"partitions":256,"partitionsQuorum":256,"partitionsAllOk":256}`), nil, nil
		case slices.Equal(argv, garageCommands.status):
			return []byte(`{"layoutVersion":1,"nodes":[{"id":"aa","isUp":true` + nodeExtra + `},{"id":"bb","isUp":true` + nodeExtra + `},{"id":"cc","isUp":false,"resyncQueueLen":999}]}`), nil, nil
		case slices.Equal(argv, garageCommands.stats) && stats != "":
			return []byte(stats), nil, nil
		default:
			return nil, nil, errors.New("not available")
		}
	}

	return readGarageInstance(context.Background(), run, garageGroupFor("s3", "garage", fakePod("s3", "garage-0", "n1", true, nil, "garage", "dxflrs/garage:v2.1.0")), noFallback(t))
}

func TestGarageTotals(t *testing.T) {
	const known = `{"blockManagerStats":{"resyncQueueLen":5,"resyncErrors":0}}`

	cases := map[string]struct {
		nodeExtra, stats string
		queue, failing   int64
		queuePartial     bool
	}{
		"both nodes answer":              {"", `{"success":{"aa":` + known + `,"bb":` + known + `},"error":{"cc":"Not connected"}}`, 10, 0, false},
		"one up node does not":           {"", `{"success":{"aa":` + known + `},"error":{"bb":"Timeout"}}`, 5, -1, true},
		"unknown answer":                 {"", `{"success":{"aa":{},"bb":{}},"error":{}}`, -1, -1, false},
		"no statistics":                  {"", "", -1, -1, false},
		"no statistics, queue in status": {`,"resyncQueueLen":7`, "", 14, -1, false},
	}

	for name, c := range cases {
		t.Run(name, func(t *testing.T) {
			inst := garageAnswers(t, c.nodeExtra, c.stats)
			if inst.ResyncQueue != c.queue || inst.ResyncErrors != c.failing || inst.ResyncQueuePartial != c.queuePartial || inst.ResyncErrorsPartial {
				t.Errorf("got queue %d (partial %v), failing %d (partial %v)", inst.ResyncQueue, inst.ResyncQueuePartial, inst.ResyncErrors, inst.ResyncErrorsPartial)
			}

			if inst.TableSyncQueue != garageUnread {
				t.Errorf("table queue made up: %d", inst.TableSyncQueue)
			}
		})
	}
}

func TestReadGarageV1Text(t *testing.T) {
	run := func(_ context.Context, _, _, _ string, argv []string) ([]byte, []byte, error) {
		if slices.Equal(argv, garageCommands.statsText) {
			return []byte(garageStatsTextV1), nil, nil
		}

		return nil, nil, errors.New("unrecognized subcommand 'json-api'")
	}

	inst := readGarageInstance(context.Background(), run, garageGroupFor("s3", "garage", fakePod("s3", "garage-0", "n1", true, nil, "garage", "dxflrs/garage:v1.3.0")),
		func(context.Context) (string, string) { return garageHealthy, "ok" })

	// Node bb did not answer: 100 and 410 are lower bounds, and "0 failing" cannot be told.
	if inst.ResyncQueue != 100 || !inst.ResyncQueuePartial || inst.ResyncErrors != garageUnread || inst.TableSyncQueue != 410 || !inst.TableSyncQueuePartial {
		t.Errorf("v1 totals: %+v", inst)
	}
}

func TestGarageHealthWithoutCounts(t *testing.T) {
	var inst garageInstance
	if err := applyGarageHealth(&inst, []byte(`{"status":"healthy","storageNodes":3,"partitions":256}`)); err != nil {
		t.Fatal(err)
	}

	if status, msg := garageVerdict(inst); status != garageHealthy || msg != "" || inst.Partitions != 0 || inst.StorageNodes != 0 {
		t.Errorf("absent counts read as 0: %s %q %+v", status, msg, inst)
	}
}
