package ichorgo

import (
	"net/url"
	"slices"
	"strconv"
	"strings"
	"time"
)

// promPack is the panels of one application, offered only when the metrics source has its
// metrics. The apps add a pack once and remember its ID, so a deleted panel stays deleted.
type promPack struct {
	ID     string       `json:"id"`
	Panels []promPreset `json:"panels"`
	// needs is, by panel ID, the metric the panel cannot do without.
	needs map[string]string
}

// Garage's own metrics (its admin port's /metrics), under the same names from v1 to v2.6.
// The queues are per pod; max drops the duplicates of a pod scraped twice.
var promPacks = []promPack{
	{ID: "garage", Panels: []promPreset{
		// Each node reports the whole cluster: the most pessimistic one counts.
		{ID: "garage-partitions", Title: "Garage replicated partitions", Unit: "percent", Legend: "{{namespace}} {{job}}",
			Query: `100 * min by (namespace, job) (cluster_partitions_all_ok) / max by (namespace, job) (cluster_partitions)`},
		{ID: "garage-resync-queue", Title: "Garage block resync queue", Unit: "count", Legend: "{{pod}} {{instance}}",
			Query: `max by (pod, instance) (block_resync_queue_length)`},
		{ID: "garage-resync-errors", Title: "Garage blocks failing to resync", Unit: "count", Legend: "{{pod}} {{instance}}",
			Query: `max by (pod, instance) (block_resync_errored_blocks)`},
		// By name pattern: v1 has no insert queue, and the sum must not need it.
		{ID: "garage-metadata-queue", Title: "Garage metadata sync queue", Unit: "count", Legend: "{{pod}} {{instance}}",
			Query: `sum by (pod, instance) ({__name__=~"table_(merkle_updater_todo|insert|gc_todo)_queue_length"})`},
		// The same queues by metadata table, the busiest pod's: which table holds the backlog.
		{ID: "garage-table-queues", Title: "Garage metadata queues by table", Unit: "count", Legend: "{{table_name}}",
			Query: `max by (table_name) (sum by (table_name, pod, instance) ({__name__=~"table_(merkle_updater_todo|insert|gc_todo)_queue_length"}))`},
	}, needs: map[string]string{
		"garage-partitions":     "cluster_partitions_all_ok",
		"garage-resync-queue":   "block_resync_queue_length",
		"garage-resync-errors":  "block_resync_errored_blocks",
		"garage-metadata-queue": "table_merkle_updater_todo_queue_length",
		"garage-table-queues":   "table_merkle_updater_todo_queue_length",
	}},
}

// promPackWindow is how recent a metric must be to count as there.
const promPackWindow = time.Hour

// PromDetectPacks returns the application panels the source sourceJSON has metrics for:
// [{id,panels:[{id,title,query,unit,legend}]}], [] when none. It asks the source itself,
// so it works alike on Prometheus, Mimir, Thanos and VictoriaMetrics, wherever the
// application runs. kubeServer is as for PromQueryRange.
func PromDetectPacks(configYAML, contextName, kubeServer, sourceJSON string) (out string, err error) {
	defer maskResult(&out, &err)

	contextName = unmaskContext(configYAML, contextName)

	if isDemoContext(configYAML, contextName) {
		return toJSON(promPacks)
	}

	src, err := parsePromSource(sourceJSON)
	if err != nil {
		return "", err
	}

	now := time.Now()
	params := url.Values{
		"match[]": {promPackSelector()},
		"start":   {strconv.FormatInt(now.Add(-promPackWindow).Unix(), 10)},
		"end":     {strconv.FormatInt(now.Unix(), 10)},
	}

	status, body, err := promGet(kubeTarget{configYAML, contextName, kubeServer}, src, "/api/v1/label/__name__/values", params)
	if err != nil {
		return "", err
	}

	names, err := parsePromMetricNames(status, body)
	if err != nil {
		return "", err
	}

	return toJSON(promPacksFor(names))
}

// promPackSelector matches the metrics the packs need, and only those.
func promPackSelector() string {
	var names []string

	for _, pack := range promPacks {
		for _, metric := range pack.needs {
			names = append(names, metric)
		}
	}

	slices.Sort(names)

	return `{__name__=~"` + strings.Join(names, "|") + `"}`
}

// promPacksFor keeps the panels whose metric is among names, and the packs left with some.
func promPacksFor(names []string) []promPack {
	out := []promPack{}

	for _, pack := range promPacks {
		var panels []promPreset

		for _, p := range pack.Panels {
			if slices.Contains(names, pack.needs[p.ID]) {
				panels = append(panels, p)
			}
		}

		if len(panels) > 0 {
			out = append(out, promPack{ID: pack.ID, Panels: panels})
		}
	}

	return out
}
