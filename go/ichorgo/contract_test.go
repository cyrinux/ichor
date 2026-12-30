package ichorgo

import (
	"bytes"
	"context"
	"encoding/json"
	"flag"
	"fmt"
	"io/fs"
	"os"
	"path/filepath"
	"slices"
	"strings"
	"testing"
	"time"

	"github.com/cyrinux/ichor/go/plugin"
	machineapi "github.com/siderolabs/talos/pkg/machinery/api/machine"
)

// The facade contract (CYR-440): golden JSON of the responses the apps read most, written from
// the demo builders. The Kotlin and Swift tests decode the same files and fail when Go writes a
// key their model does not read, so a renamed json tag cannot drift into a silent default.
// Rewrite them with `just contract-update` after changing one of these types.

var updateContract = flag.Bool("update-contract", false, "rewrite go/ichorgo/testdata/contract/*.json")

const contractDir = "testdata/contract"

// contractNow freezes the demo's clock, so a fixture is the same on every run.
var contractNow = time.Date(2026, 1, 2, 3, 4, 5, 0, time.UTC)

var contractFixtures = []struct {
	name  string
	build func() any
}{
	{"cluster-overview", func() any { return clusterOverview{Context: "demo", Nodes: demoNodes()} }},
	{"kube-pods", func() any { return kubePodList{Pods: demoPods()} }},
	{"kube-workloads", func() any { return kubeWorkloadList{Workloads: demoKubeWorkloads()} }},
	{"kube-cronjobs", func() any { return kubeCronJobList{CronJobs: demoCronJobs(contractNow)} }},
	{"kube-nodes", func() any { return demoEKSNodes() }},
	{"kube-nodegroups", func() any { return demoNodeGroups(contractNow) }},
	// The control plane upgrade plan: the demo's, and one with the update in progress.
	{"eks-upgrade-plan", func() any { return demoEKSUpgradePlan(contractNow) }},
	{"eks-upgrade-plan-running", func() any {
		p := noEKSUpgradePlan()
		p.Installed, p.Cluster, p.Region, p.Version, p.Status, p.Next = true, "prod", "eu-west-3", "1.33", eksClusterUpdating, "1.34"
		p.Updating = &nodeGroupUpdate{ID: "c-run", Status: eksUpdateRunning, Type: "VersionUpdate", Errors: []nodeGroupIssue{}}
		p.Groups = []string{"system"}
		p.Blockers = eksUpgradeBlockers(p)

		return p
	}},
	{"kube-nodegroup-update", func() any {
		return nodeGroupUpdate{
			ID: "0f4c2a8e-update", Status: "Failed", Type: "ConfigUpdate",
			Errors: []nodeGroupIssue{{
				Code: "AsgInstanceLaunchFailures", Message: "Could not launch On-Demand Instances",
				ResourceIDs: []string{"eks-system-asg"},
			}},
		}
	}},
	// A node directory with each entry type (fixed times: the demo's follow the clock).
	{"node-files", func() any {
		return buildNodeDirListing("/var/log", []*machineapi.FileInfo{
			{Name: "/var/log/pods", IsDir: true, Modified: contractNow.Unix()},
			{Name: "/var/log/containers.log", Size: 2048, Modified: contractNow.Unix()},
			{Name: "/var/log/current", Mode: uint32(fs.ModeSymlink), Link: "/var/log/pods"},
		})
	}},
	{"node-file-read", func() any {
		f, _ := demoNodeFileRead(machineConfigPath)

		return f
	}},
	// One pod's usage with its containers (the pod sheet); the demo's postgres runs a sidecar.
	{"kube-top-pod", func() any { return demoTopPod("demo", "postgres-0")() }},
	// A pod's actions: a demo pod that restarted, with a read-only role (Shell, Port-forward
	// and Delete refused), every client flag on and a flow source; terminating, so Delete has
	// its why too. The trim keeps three actions: the ones carrying denied, target and why (the
	// order is a unit test).
	{"pod-actions", func() any {
		i := slices.IndexFunc(demoPods(), func(p kubePod) bool { return p.Name == "worker-6f4b8-uvwxy" })
		pod := demoPods()[i]
		pod.Status = "Terminating"
		access := allowAll("demo")
		refused := func(verb, resource string) kubeAccess {
			return kubeAccess{Verb: verb, Resource: resource, Namespace: "demo", Reason: "RBAC: no rule"}
		}
		access.Actions["execPod"] = refused("create", "pods/exec")
		access.Actions["debugPod"] = refused("patch", "pods/ephemeralcontainers")
		access.Actions["portForwardPod"] = refused("create", "pods/portforward")
		access.Actions["deletePod"] = refused("delete", "pods")
		client := podActionsClient{Platform: "android", AI: true, LogsBackend: true}

		l := buildPodActions("demo", pod.Name, podFactsOf(pod, true, true, client), access)
		l.Actions = slices.DeleteFunc(l.Actions, func(a podAction) bool { return a.ID != "shell" && a.ID != "openOwner" && a.ID != "delete" })

		return l
	}},
	{"argocd", func() any { return demoArgoCD(contractNow) }},
	{"flux", func() any { return demoFlux(contractNow) }},
	{"alerts", func() any { return groupAMAlerts(demoAMAlerts(contractNow)) }},
	{"checkup", func() any { return demoCheckup(contractNow, "en") }},
	{"inventory", func() any { return demoInventory(contractNow.UnixMilli()) }},
	{"image-report", func() any { return demoImageReport(contractNow.UnixMilli()) }},
	{"kubespan", func() any { return demoKubeSpan() }},
	{"topology", func() any { return demoTopology() }},
	// The network map (netmap.Map) every map view draws; the demo app with a root cause.
	{"netmap", func() any { return demoArgoNetwork("demo-worker") }},
	// Written out: the demo's since is its clock's, inside a string the fixture cannot freeze.
	{"kubespan-mesh", func() any {
		return kubespanMeshHealth{
			Context: "demo", Checked: true, Partial: false, Links: 3, Broken: 1,
			Issues: map[string]string{"node-a|node-b": "critical|neverHandshaked|0|node-a|node-b"},
		}
	}},
	// A node's containers with its Talos containers (NodeContainers), CPU and memory frozen; the
	// trim keeps three entries, so no Kubernetes container (the ordering is a unit test).
	{"talos-containers", func() any {
		talos := demoTalosContainers(nodeOverview{Hostname: demoTalosContainersHost})
		talos[0].CPUNanos = 4e9

		return containerList{At: contractNow.UnixMilli(), Containers: withWaitingLists(slices.Concat([]containerInfo{
			{ID: "apid", Namespace: containerNSSystem, Name: "apid", Image: "talos/apid", Status: "RUNNING", Pid: 102, Memory: 24 << 20},
		}, talos))}
	}},
	{"talos-containers-health", func() any {
		return talosContainersHealthOf("demo", []talosContainersEntry{
			{Node: "192.0.2.20", Hostname: demoTalosContainersHost, Containers: demoTalosContainers(nodeOverview{Hostname: demoTalosContainersHost})},
			{Node: "192.0.2.21", Error: "connection refused"},
		})
	}},
	{"cluster-updates", func() any {
		u := demoClusterUpdates(contractNow)
		sortUpdates(&u)

		return u
	}},
	// The GitOps diffs and the Helm reads (contract_gitops_test.go).
	{"flux-diff", contractFluxDiff},
	{"argocd-diff", contractArgoDiff},
	{"helm-releases", func() any { return demoHelmReleases() }},
	{"helm-release", contractHelmRelease},
	{"helm-rollback-plan", contractHelmRollbackPlan},
	{"helm-rollback-progress", contractHelmRollbackProgress},
	// The Scaleway create card: the demo's options, and a key's test with invented ids.
	{"scaleway-options", func() any { return demoScalewayOptions() }},
	{"scaleway-test", func() any {
		return scwTestResult{Project: "11111111-1111-1111-1111-111111111111", Zone: scwDefaultZone, CanCreate: true, Checked: true, Account: "SCWEXAMPLEACCESSKEY0"}
	}},
	// The Scaleway image run: its estimate and the result OnDone gets (invented ids).
	{"scaleway-image-estimate", func() any {
		return scwImageCost{
			Type: "DEV1-S", Hourly: "0.0099", Minutes: scwImageMinutes, Currency: "EUR", SnapshotGB: scwImageVolumeGB,
			Note: "Scaleway's API gives no snapshot price: the 10 GB Block Storage snapshot is billed per GB-month until it is deleted",
		}
	}},
	{"scaleway-image-result", func() any {
		return scwImageResult{
			ImageID: "33333333-3333-3333-3333-333333333333", SnapshotID: "44444444-4444-4444-4444-444444444444",
			Name: "talos-" + demoTalosVersion + "-scaleway-amd64-376567988ad3", Arch: bootArchAMD64, TalosVersion: demoTalosVersion,
			Schematic: "376567988ad370138ad8b2698212367b8edcb69b5fd68c80be1f2ec7d603b4ba", SizeGB: scwImageVolumeGB,
		}
	}},
	// The OVHcloud image run's cost line and result (invented ids).
	{"ovh-image-estimate", func() any {
		return ovhImageCost{Flavor: "d2-2", Hourly: "0.0099", Currency: "EUR", Region: "GRA11"}
	}},
	{"ovh-image-result", func() any {
		return ovhImageResult{
			ImageID: "55555555-5555-4555-8555-555555555555", Name: "talos-" + demoTalosVersion + "-376567988ad3",
			Region: "GRA11", SizeGB: 2.5, Created: "2026-01-02T03:04:05Z",
		}
	}},
	// The Scaleway guided security group (invented ids and documentation addresses).
	{"scaleway-network", func() any {
		return scwNetworkResult{
			SecurityGroupID: "55555555-5555-5555-5555-555555555555", Name: scwNetworkGroup, Created: true, PhoneIP: "203.0.113.7",
			Rules: []scwNetworkRule{
				{Protocol: "all", Source: "198.51.100.10/32", Description: "cp-1"},
				{Protocol: "tcp", Port: awsTalosAPIPort, Source: "203.0.113.7/32", Description: "this phone"},
			},
			Warnings: []string{"the member worker-2 has no public IPv4 (only 10.0.0.12): the new node will not see it as a source, so the group does not let it in"},
		}
	}},
	{"update-proposal-plan", contractUpdatePlan},
	{"diag-entries", contractDiagEntries},
	// A coloured logfmt line: clean fields and its spans.
	{"log-entry", func() any {
		return parseLogLine("\x1b[1;38;5;208mlevel\x1b[0m=error \x1b[3;4;36mmsg\x1b[0m=\"upstream timeout\" \x1b[2;41mpeer\x1b[0m=10.0.0.7", contractNow)
	}},
	{"oncall-incidents", func() any {
		alerts := demoAMAlerts(contractNow)
		inputs := make([]onCallAmAlert, 0, len(alerts))

		for _, a := range alerts {
			inputs = append(inputs, onCallAmAlert{Fingerprint: a.Fingerprint, Labels: a.Labels})
		}

		return matchOnCall(demoOnCall(contractNow), inputs)
	}},
	{"fleet-summary", func() any {
		now := contractNow.UnixMilli()

		return summarizeFleet(demoFleetEntries(now), now)
	}},
	{"plugin-index", func() any {
		return pluginIndexAnswer{
			URL: defaultPluginIndexURL, GeneratedAt: "2026-01-02T03:04:05Z",
			Plugins: []pluginIndexItem{{
				IndexEntry: plugin.IndexEntry{
					ID: "demo-sleep", Name: "Demo Sleep", Description: "Sleep schedules", Version: plugin.SchemaVersion,
					URL:    "https://raw.githubusercontent.com/cyrinux/ichor/main/go/plugin/drafts/demo-sleep.yaml",
					SHA256: strings.Repeat("a", 64), Resources: []string{"sleepinfos.kube-green.com", "secrets"},
					Icon: "kube-green", Website: "https://example.com", Maintainer: "cyrinux/ichor",
				},
				Installed: true,
			}},
		}
	}},
}

// contractDiagEntries is DiagEntries' shape, newest first: a failed call with its error, a core
// trace step and an app line without attributes.
func contractDiagEntries() any {
	at := contractNow.UnixMilli()

	return []diagEntry{
		{
			At: at, Level: "warn", Component: "api", Msg: "call failed",
			Attrs: map[string]any{"fn": "ClusterOverview"}, Err: "dial tcp <redacted>: connection refused",
		},
		{At: at, Level: "info", Component: "trace", Msg: "startup step", Attrs: map[string]any{"step": "config.parse", "ms": 12}},
		{At: at, Level: "info", Component: "ios", Msg: "startup app.init start"},
	}
}

// contractUpdatePlan is the demo's plan for podinfo, its exporter and ingress-nginx, its branch
// frozen.
func contractUpdatePlan() any {
	u := demoClusterUpdates(contractNow)

	var items []updateProposalItem

	for _, v := range []any{u.Images[0], u.Images[1], u.Charts[0]} {
		b, _ := json.Marshal(v) //nolint:errcheck

		var it updateProposalItem
		_ = json.Unmarshal(b, &it) //nolint:errcheck
		it.Version = ""
		items = append(items, it)
	}

	plan, err := planUpdateProposal(context.Background(), demoUpdateEditEnv(), demoUpdateProposalRepo(), items)
	if err != nil {
		panic(err)
	}

	plan.Branch = "ichor/update-3-dependencies-0001"

	return plan
}

// contractJSON is v as a fixture: indented, map keys sorted (encoding/json does), lists cut to
// their first three items so a file stays small, epoch instants frozen to contractNow.
func contractJSON(t *testing.T, v any) []byte {
	t.Helper()

	raw, err := json.Marshal(v)
	if err != nil {
		t.Fatal(err)
	}

	var tree any
	if err := json.Unmarshal(raw, &tree); err != nil {
		t.Fatal(err)
	}

	out, err := json.MarshalIndent(contractTrim(tree), "", "  ")
	if err != nil {
		t.Fatal(err)
	}

	return append(out, '\n')
}

func contractTrim(v any) any {
	switch v := v.(type) {
	case map[string]any:
		for k, item := range v {
			v[k] = contractTrim(item)
		}

		return v
	case []any:
		if len(v) > 3 {
			v = v[:3]
		}

		for i, item := range v {
			v[i] = contractTrim(item)
		}

		return v
	case float64:
		// Instants (2020-2039, epoch s or ms) the demo takes from the clock at start: the frozen one.
		switch {
		case v >= 1.6e12 && v < 2.2e12:
			return float64(contractNow.UnixMilli())
		case v >= 1.6e9 && v < 2.2e9:
			return float64(contractNow.Unix())
		}

		return v
	default:
		return v
	}
}

func TestContractFixtures(t *testing.T) {
	seen := map[string]bool{}

	for _, f := range contractFixtures {
		t.Run(f.name, func(t *testing.T) {
			got := contractJSON(t, f.build())
			if again := contractJSON(t, f.build()); !bytes.Equal(got, again) {
				t.Fatalf("%s is not deterministic: freeze what changes between runs", f.name)
			}

			if len(got) > 64<<10 {
				t.Fatalf("%s is %d bytes, keep a fixture under 64 KiB", f.name, len(got))
			}

			path := filepath.Join(contractDir, f.name+".json")
			seen[f.name+".json"] = true

			if *updateContract {
				if err := os.MkdirAll(contractDir, 0o755); err != nil {
					t.Fatal(err)
				}

				if err := os.WriteFile(path, got, 0o644); err != nil {
					t.Fatal(err)
				}

				return
			}

			want, err := os.ReadFile(path)
			if err != nil {
				t.Fatalf("%v: run `just contract-update`", err)
			}

			if line, ok := firstDiff(want, got); !ok {
				t.Fatalf("%s changed at line %d: %s\nrun `just contract-update`, then fix the Kotlin and Swift models the app tests point at", path, line.n, line.text)
			}
		})
	}

	entries, err := os.ReadDir(contractDir)
	if err != nil {
		t.Fatal(err)
	}

	for _, e := range entries {
		if !seen[e.Name()] && !*updateContract {
			t.Errorf("%s has no fixture builder: remove it or add one", filepath.Join(contractDir, e.Name()))
		}
	}
}

type diffLine struct {
	n    int
	text string
}

// firstDiff is the first line where got differs from want; ok when they are the same.
func firstDiff(want, got []byte) (diffLine, bool) {
	if bytes.Equal(want, got) {
		return diffLine{}, true
	}

	w, g := strings.Split(string(want), "\n"), strings.Split(string(got), "\n")
	for i := range max(len(w), len(g)) {
		wl, gl := "", ""
		if i < len(w) {
			wl = w[i]
		}

		if i < len(g) {
			gl = g[i]
		}

		if wl != gl {
			return diffLine{i + 1, fmt.Sprintf("want %q, got %q", strings.TrimSpace(wl), strings.TrimSpace(gl))}, false
		}
	}

	return diffLine{}, true
}

func TestContractFixturesAreListedOnce(t *testing.T) {
	names := make([]string, 0, len(contractFixtures))
	for _, f := range contractFixtures {
		names = append(names, f.name)
	}

	slices.Sort(names)

	if len(slices.Compact(slices.Clone(names))) != len(names) {
		t.Fatalf("duplicate fixture names: %v", names)
	}
}
