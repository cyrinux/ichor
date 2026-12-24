package ichorgo

import (
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"slices"
	"strings"
	"testing"

	"github.com/cyrinux/ichor/go/plugin"
)

// The Dragonfly instance's row: its own pods with their node, and its Fail over now
// (native:dragonfly-fail-over), over the pods of plugin_dragonflydb_action_test.go.

func instanceRow(t *testing.T, tree plugin.Tree, name string) plugin.TreeRow {
	t.Helper()

	for _, row := range rookCard(t, tree, "instances").Rows {
		if row.Title == name {
			return row
		}
	}

	t.Fatalf("no instance row %s", name)

	return plugin.TreeRow{}
}

func failOverInstance(f *fakeKubeAPI, name string) error {
	return KubePluginAction(f.kubeconfigFor(f.URL), "admin@test", "", "dragonfly", "failOverInstance", "app", name, "")
}

// Each instance lists its own pods, the master first, with role, node and state; its button is
// on only with one master and a replica ready to take over.
func TestDragonflyInstanceRow(t *testing.T) {
	dragonflyBuiltin(t)

	pods := dfRawPods()
	mapAt(pods[1], "spec")["nodeName"] = "node-2"
	// The replica comes first in the API's list.
	pods[0], pods[1] = pods[1], pods[0]
	dfActionAPI(t, pods)

	tree := pluginData(t, "cfg", "ctx", "", "dragonfly", "", "")

	for name, want := range map[string]string{
		"ha":    "[[ha-0 master node-1 Ready] [ha-1 replica node-2 Ready]] true",
		"lone":  "[[lone-0 master node-1 Ready]] false",
		"gated": "[[gated-0 master node-1 Ready] [gated-1 replica node-1 Syncing]] false",
		"tired": "[[tired-0 master node-1 Ready] [tired-1 replica node-1 Not ready]] false",
	} {
		row := instanceRow(t, tree, name)
		b := forceSyncButton(t, row, "Fail over now")

		if got := fmt.Sprint(rowSection(row, "table").Rows, " ", b["enabled"]); got != want {
			t.Errorf("%s: %s, want %s", name, got, want)
		}

		reason, _ := b["disabledReason"].(string)
		if b["id"] != "failOverInstance" || b["confirm"] != "typedName" || (b["enabled"] == false) != (reason == "needs a master with a ready replica") {
			t.Errorf("%s: button %+v", name, b)
		}

		if node := rowItems(row, "keyValues")["Master node"]["value"]; node != "node-1" {
			t.Errorf("%s: master node %v", name, node)
		}
	}

	fr := instanceRow(t, pluginData(t, "cfg", "ctx", "", "dragonfly", "", "fr"), "gated")
	if got := fmt.Sprint(rowSection(fr, "table").Rows); got != "[[gated-0 maître node-1 Prêt] [gated-1 réplique node-1 Synchronisation]]" {
		t.Errorf("French pods %s", got)
	}
}

// The instance's fail over deletes its master pod, pinned to its uid, and is recorded on the
// instance.
func TestDragonflyFailOverInstanceDeletesTheMaster(t *testing.T) {
	withDataDir(t)
	SetAuditEventClusters("")
	dragonflyBuiltin(t)

	f := dfActionAPI(t, dfRawPods())
	if err := failOverInstance(f, "ha"); err != nil {
		t.Fatal(err)
	}

	got := mutation(t, f)
	if got.method != http.MethodDelete || got.path != dfPodsPath+"/ha-0" {
		t.Fatalf("got %s %s", got.method, got.path)
	}

	var opts map[string]any
	if err := json.Unmarshal([]byte(got.body), &opts); err != nil {
		t.Fatal(err)
	}

	if !equalJSON(t, opts, map[string]any{
		"apiVersion": "v1", "kind": "DeleteOptions", "propagationPolicy": "Background",
		"preconditions": map[string]any{"uid": "uid-ha-0"},
	}) {
		t.Errorf("delete options %s", got.body)
	}

	entries := readAudit(t, "", "plugin:dragonfly:failOverInstance")
	if len(entries) != 1 || entries[0].Outcome != auditOK || entries[0].Namespace != "app" || entries[0].Object != "Dragonfly/ha" {
		t.Errorf("audit %+v", entries)
	}
}

// Nothing is deleted without exactly one master and a replica ready to take over, be it as the
// plugin reads the pods or, when they change right after, as the action reads them again.
func TestDragonflyFailOverInstanceRefused(t *testing.T) {
	twoMasters := append(dfRawPods(), dfRawPod("ha", "ha-2", "master", true, false))

	leaving := dfRawPods()
	mapAt(leaving[1], "metadata")["deletionTimestamp"] = "2026-10-16T12:00:00Z"

	const disabled, changed = "needs a master with a ready replica", "changed since it was checked"

	for _, tt := range []struct {
		name, instance string
		pods, again    []map[string]any
		message        string
	}{
		{"one pod", "lone", dfRawPods(), nil, disabled},
		{"syncing replica", "gated", dfRawPods(), nil, disabled},
		{"replica down", "tired", dfRawPods(), nil, disabled},
		{"two masters", "ha", twoMasters, nil, disabled},
		{"replica gone meanwhile", "ha", dfRawPods(), dfRawPods()[:1], changed},
		{"replica leaving meanwhile", "ha", dfRawPods(), leaving, changed},
		{"second master meanwhile", "ha", dfRawPods(), twoMasters, changed},
		{"replica syncing meanwhile", "ha", dfRawPods(), []map[string]any{dfRawPods()[0], dfRawPod("ha", "ha-1", "replica", true, true)}, changed},
	} {
		t.Run(tt.name, func(t *testing.T) {
			withDataDir(t)
			SetAuditEventClusters("")
			dragonflyBuiltin(t)

			f := dfActionAPI(t, tt.pods)
			if tt.again != nil {
				first, again := f.answerQuery, rawPodsBySelector(t, tt.again)
				f.answerQuery = func(path, query string) (string, bool) {
					// Only the action's own read names the instance.
					if strings.Contains(query, "app%3D"+tt.instance) {
						return again(path, query)
					}

					return first(path, query)
				}
			}

			err := failOverInstance(f, tt.instance)

			var apiErr *kubeAPIError
			if !errors.As(err, &apiErr) || apiErr.Code != http.StatusConflict || !strings.Contains(apiErr.Message, tt.message) {
				t.Errorf("got %v", err)
			}

			if slices.ContainsFunc(f.recorded(), func(r fakeKubeRequest) bool { return r.method != http.MethodGet }) {
				t.Errorf("sent anyway: %+v", f.recorded())
			}

			if entries := readAudit(t, "", "plugin:dragonfly:failOverInstance"); len(entries) != 1 || entries[0].Outcome != auditFailed {
				t.Errorf("audit %+v", entries)
			}
		})
	}
}

// The demo shows the button and never runs it; the can-I row is what the action asks for.
func TestDragonflyFailOverInstanceDemoAndAccess(t *testing.T) {
	dragonflyBuiltin(t)
	noKubeDial(t)

	demo := demoKubeconfigForTest(t)
	tree := pluginData(t, demo, demoKubeContext, "", "dragonfly", "", "")

	for name, want := range map[string]bool{"queue-cache": true, "cart-cache": false, "feature-flags": false, "job-locks": false} {
		if b := forceSyncButton(t, instanceRow(t, tree, name), "Fail over now"); b["enabled"] != want {
			t.Errorf("demo %s: %+v", name, b)
		}
	}

	if err := KubePluginAction(demo, demoKubeContext, "", "dragonfly", "failOverInstance", "demo-shop", "queue-cache", ""); !errors.Is(err, errDemoUnavailable) {
		t.Errorf("demo: %v", err)
	}

	want := []accessNeed{
		{ssarAttributes{Verb: "list", Group: "", Resource: "pods"}, true},
		{ssarAttributes{Verb: "delete", Group: "", Resource: "pods"}, true},
		{ssarAttributes{Verb: "get", Group: "dragonflydb.io", Resource: "dragonflies"}, true},
	}
	if got := kubeActionChecks["plugin:dragonfly:failOverInstance"]; !slices.Equal(got, want) {
		t.Errorf("can-I row %+v, want %+v", got, want)
	}
}
