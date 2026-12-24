package ichorgo

import (
	"encoding/json"
	"strings"
	"testing"
)

func detectPacks(t *testing.T, answer string) ([]promPack, error) {
	t.Helper()

	useFakeKube(t, newFakeKubeAPI(t, map[string]string{
		"GET /api/v1/namespaces/monitoring/services/mimir-nginx:80/proxy/prometheus/api/v1/label/__name__/values": answer,
	}))

	out, err := PromDetectPacks("cfg", "ctx", "", `{"mode":"proxy","namespace":"monitoring","service":"mimir-nginx","port":80,"pathPrefix":"/prometheus"}`)
	if err != nil {
		return nil, err
	}

	var packs []promPack
	if err := json.Unmarshal([]byte(out), &packs); err != nil || packs == nil {
		t.Fatalf("%s: %v", out, err)
	}

	return packs, nil
}

func TestPromDetectPacks(t *testing.T) {
	packs, err := detectPacks(t, `{"status":"success","data":["block_resync_errored_blocks","block_resync_queue_length","cluster_partitions_all_ok","table_merkle_updater_todo_queue_length"]}`)
	if err != nil || len(packs) != 1 || packs[0].ID != "garage" || len(packs[0].Panels) != 4 {
		t.Fatalf("garage: %+v %v", packs, err)
	}

	// Only the panels that have their metric.
	packs, err = detectPacks(t, `{"status":"success","data":["block_resync_queue_length","up"]}`)
	if err != nil || len(packs) != 1 || len(packs[0].Panels) != 1 || packs[0].Panels[0].ID != "garage-resync-queue" {
		t.Fatalf("partial: %+v %v", packs, err)
	}

	packs, err = detectPacks(t, `{"status":"success","data":["up"]}`)
	if err != nil || len(packs) != 0 {
		t.Fatalf("no garage: %+v %v", packs, err)
	}

	// A source that fails is an error, not "no Garage": the apps ask again next time.
	if _, err = detectPacks(t, `{"status":"error","errorType":"internal","error":"boom"}`); err == nil {
		t.Fatal("a failed detection passed for an empty one")
	}
}

func TestPromPacksAreComplete(t *testing.T) {
	cfg, err := DemoConfig()
	if err != nil {
		t.Fatal(err)
	}

	src := `{"mode":"proxy","namespace":"monitoring","service":"prometheus-operated","port":9090}`

	for _, pack := range promPacks {
		for _, p := range pack.Panels {
			metric := pack.needs[p.ID]
			if metric == "" || !strings.Contains(promPackSelector(), metric) {
				t.Errorf("%s: no needed metric", p.ID)
			}

			out, err := PromQueryRange(cfg, "Demo cluster", "", src, p.Query, 1, 3600, 0)
			if err != nil || strings.Contains(out, `"series":[]`) {
				t.Errorf("%s in the demo: %s %v", p.ID, out, err)
			}
		}
	}

	if out, err := PromDetectPacks(cfg, "Demo cluster", "", src); err != nil || !strings.Contains(out, "garage-partitions") {
		t.Errorf("demo: %s %v", out, err)
	}
}
