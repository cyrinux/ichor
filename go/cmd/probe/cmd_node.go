package main

import (
	"encoding/json"
	"errors"
	"flag"
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"

	"github.com/cyrinux/ichor/go/ichorgo"
)

// stderrTrace prints the startup trace (-timing) to stderr, one step per line, so the
// command's JSON on stdout stays clean: `probe overview -timing`, `probe parse -timing`.
type stderrTrace struct{}

func (stderrTrace) OnTrace(raw string) { fmt.Fprintln(os.Stderr, formatTrace(raw)) }

// formatTrace turns a trace step's JSON into "trace overview.all_nodes 1234 ms count=8 unreachable=1".
func formatTrace(raw string) string {
	var s struct {
		Step        string `json:"step"`
		Ms          int64  `json:"ms"`
		Count       int    `json:"count"`
		Unreachable int    `json:"unreachable"`
	}

	if err := json.Unmarshal([]byte(raw), &s); err != nil {
		return "trace: " + raw
	}

	line := fmt.Sprintf("trace %s %d ms", s.Step, s.Ms)
	if s.Count > 0 {
		line += fmt.Sprintf(" count=%d", s.Count)
	}

	if s.Unreachable > 0 {
		line += fmt.Sprintf(" unreachable=%d", s.Unreachable)
	}

	return line
}

// Talos nodes and the cluster.
var nodeCommands = []command{
	{name: "join-inspect", args: "ADDRESS", noConfig: true, run: func(e env) (out string, err error) {
		// Read-only: a node in maintenance mode over the insecure maintenance API.
		return ichorgo.MaintenanceNodeInspect(flag.Arg(1), 0)
	}},
	{name: "join", args: "ADDRESS TEMPLATE ROLE HOSTNAME DISK [STATIC-CIDR|-] [replace]", run: func(e env) (out string, err error) {
		// Writes for real: sends TEMPLATE's config, with the cluster's secrets, to the node in
		// maintenance mode at ADDRESS, which installs Talos to DISK and joins. "replace": the
		// node replaces a member discovery still lists under HOSTNAME. Disposable clusters only.
		static := flag.Arg(6)
		if static == "-" || static == "replace" {
			static = ""
		}

		replace := flag.Arg(6) == "replace" || flag.Arg(7) == "replace"
		j := joinProbe{done: make(chan string, 1)}
		ichorgo.StartNodeJoin(e.cfg, e.context, flag.Arg(1), flag.Arg(2), flag.Arg(3), flag.Arg(4), flag.Arg(5), static, "", replace, j)

		return "done: " + <-j.done, nil
	}},
	{name: "new-cluster", args: "prepare|start NAME ADDRESS DISK [TALOS-VERSION|-] [K8S-VERSION|-] [yes]", noConfig: true, run: func(e env) (out string, err error) {
		// prepare: read-only, prints the draft (its talosconfig is a credential). start
		// (with "yes"): writes for real: stores talosconfig-NAME here, then sends the config to
		// the machine in maintenance mode at ADDRESS, which erases DISK and becomes the only
		// control plane of NAME. Disposable machines only.
		return newClusterProbe(flag.Arg(1), flag.Arg(2), flag.Arg(3), flag.Arg(4), flag.Arg(5), flag.Arg(6), flag.Arg(7))
	}},
	{name: "boot-media", args: "[TEMPLATE|-] [amd64|arm64|-] [secure-boot]", run: func(e env) (out string, err error) {
		// Read-only: what boots a new machine of the cluster (Image Factory links, booter
		// command, Omni's join arguments). The Omni arguments carry the join token.
		template, arch := flag.Arg(1), flag.Arg(2)
		if template == "-" {
			template = ""
		}

		if arch == "-" {
			arch = ""
		}

		return ichorgo.NodeBootMedia(e.cfg, e.context, template, arch, flag.Arg(3) == "secure-boot")
	}},
	{name: "node-user-data", args: "[TEMPLATE|-] [worker|controlplane|-] [HOSTNAME|-] [DISK|-]", run: func(e env) (out string, err error) {
		// Read-only, but the output is a credential: Omni's join config (its join token), or a
		// new member's full config with the cluster's secrets (recorded in the activity log).
		args := make([]string, 4)
		for i := range args {
			if a := flag.Arg(i + 1); a != "-" {
				args[i] = a
			}
		}

		return ichorgo.NodeCloudUserData(e.cfg, e.context, args[0], args[1], args[2], args[3], "")
	}},
	{name: "upgrade-ext", args: "NODE IMAGE", run: func(e env) (out string, err error) {
		// Read-only: the node's extensions against the Image Factory's list for IMAGE's version.
		return ichorgo.UpgradeExtensionCheck(e.cfg, e.context, flag.Arg(1), flag.Arg(2))
	}},
	{name: "kubespan-diag", args: "[NODE]", run: func(e env) (out string, err error) {
		// Read-only: one node's peers and their verdicts, or every node compared.
		if flag.Arg(1) == "" {
			return ichorgo.KubeSpanDiagnosticsAll(e.cfg, e.context)
		}

		return ichorgo.KubeSpanDiagnostics(e.cfg, e.context, flag.Arg(1))
	}},
	{name: "nettool", args: "NODE dns|ping|port|trace|http TARGET [OPTIONS-JSON]", run: func(e env) (out string, err error) {
		// Read-only, but runs a privileged netshoot container on NODE (os:admin).
		return netToolRun(e.cfg, e.context, flag.Arg(1), flag.Arg(2), flag.Arg(3), flag.Arg(4)), nil
	}},
	{name: "cluster-upgrade-plan", args: "VERSION", run: func(e env) (out string, err error) {
		// Read-only: the order, each node's checks.
		return ichorgo.ClusterUpgradePlan(e.cfg, e.context, e.kubeServer, flag.Arg(1))
	}},
	{name: "cluster-upgrade", args: "VERSION [drain]", run: func(e env) (out string, err error) {
		// Upgrades every node for real, one at a time; a rerun resumes. Acknowledges the risks.
		m := maintenanceProbe{done: make(chan string, 1)}
		ichorgo.StartClusterUpgrade(e.cfg, e.context, e.kubeServer, flag.Arg(1), flag.Arg(2) == "drain", true, m)
		out = "done: " + <-m.done

		return out, err
	}},
	{name: "parse", args: "", run: func(e env) (out string, err error) {
		out, err = ichorgo.ParseConfig(e.cfg)

		return out, err
	}},
	{name: "overview", args: "[-stream]", run: func(e env) (out string, err error) {
		if e.stream {
			return overviewStream(e.cfg, e.context)
		}

		out, err = ichorgo.ClusterOverview(e.cfg, e.context)

		return out, err
	}},
	{name: "services", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeServices(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "resources", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeResources(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "logs", args: "NODE SERVICE", run: func(e env) (out string, err error) {
		out, err = ichorgo.ServiceLogs(e.cfg, e.context, flag.Arg(1), flag.Arg(2), 20)

		return out, err
	}},
	{name: "dmesg", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.KernelLogs(e.cfg, e.context, flag.Arg(1), 20)

		return out, err
	}},
	{name: "logstats", args: "NODE SERVICE...", run: func(e env) (out string, err error) {
		if flag.NArg() < 2 {
			fail(fmt.Errorf("usage: probe logstats NODE [SERVICE...]"))
		}

		out = logStats(e.cfg, e.context, flag.Arg(1), flag.Args()[2:])

		return out, err
	}},
	{name: "parse-log", args: "LINE", noConfig: true, run: func(env) (out string, err error) {
		if flag.NArg() != 2 {
			fail(fmt.Errorf("usage: probe parse-log LINE"))
		}

		return ichorgo.ParseLogLine(flag.Arg(1)), nil
	}},
	{name: "machineconfig", args: "NODE", run: func(e env) (out string, err error) {
		// Redacted: never print secrets from the probe.
		out, err = ichorgo.NodeMachineConfig(e.cfg, e.context, flag.Arg(1), false)

		return out, err
	}},
	{name: "containers", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeContainers(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "container-restart", args: "NODE NAMESPACE ID", run: func(e env) (out string, err error) {
		// Restarts the container for real (NAMESPACE: system, taloscontainers or k8s.io).
		err = ichorgo.ContainerRestart(e.cfg, e.context, flag.Arg(1), flag.Arg(2), flag.Arg(3))

		return "restarted", err
	}},
	{name: "events", args: "NODE", run: func(e env) (out string, err error) {
		l := &eventPrinter{done: make(chan string, 1), max: 15}
		l.run = ichorgo.StartEvents(e.cfg, e.context, flag.Arg(1), 10, l)
		out = "done: " + <-l.done

		return out, err
	}},
	{name: "processes", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeProcesses(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "talosconfig-probe", args: "", run: func(e env) (out string, err error) {
		// Issue a short-lived read-only config, print only its summary (no key material) and
		// discard it.
		var tc string
		if tc, err = ichorgo.GenerateTalosconfig(e.cfg, e.context, "os:reader", 1); err == nil {
			out, err = ichorgo.ParseConfig(tc)
		}

		return out, err
	}},
	{name: "network", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeNetwork(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "connections", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeConnections(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "time", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeTime(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "cluster-time", args: "", run: func(e env) (out string, err error) {
		out, err = ichorgo.ClusterTime(e.cfg, e.context)

		return out, err
	}},
	{name: "hardware", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeHardware(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "sensor-health", run: func(e env) (string, error) {
		// What the monitor's temperature alert reads: every node's hottest sensor.
		return ichorgo.ClusterSensorHealth(e.cfg, e.context)
	}},
	{name: "sensors", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeSensors(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "node-files", args: "NODE [DIR]", run: func(e env) (string, error) {
		// node-files NODE [DIR]: a directory's entries, like talosctl ls (DIR "": /var/log).
		return ichorgo.NodeFiles(e.cfg, e.context, flag.Arg(1), flag.Arg(2))
	}},
	{name: "node-read", args: "NODE PATH", run: func(e env) (string, error) {
		// node-read NODE PATH: a file's text, like talosctl read, capped and redacted.
		return ichorgo.NodeFileRead(e.cfg, e.context, flag.Arg(1), flag.Arg(2))
	}},
	{name: "images", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeImages(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "image-pull", args: "IMAGE [NODES] [system|cri]", run: func(e env) (out string, err error) {
		// Pulls IMAGE for real on NODES (comma-separated; empty: every node), into the system
		// namespace unless told otherwise.
		ns := flag.Arg(3)
		if ns == "" {
			ns = "system"
		}

		m := maintenanceProbe{done: make(chan string, 1)}
		ichorgo.StartImagePull(e.cfg, e.context, flag.Arg(2), flag.Arg(1), ns, m)
		out = "done: " + <-m.done

		return out, err
	}},
	{name: "system-images", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.TalosSystemImages(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "topology", args: "", run: func(e env) (out string, err error) {
		out, err = ichorgo.ClusterTopology(e.cfg, e.context)

		return out, err
	}},
	{name: "kubespan-mesh", run: func(e env) (string, error) {
		// What the monitor's tunnel alert reads: the broken links of every node's peers.
		return ichorgo.KubeSpanMeshHealth(e.cfg, e.context)
	}},
	{name: "stats", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeStats(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "clusterstats", args: "[-nodes A,B]", run: func(e env) (out string, err error) {
		// The apps pass the node list newline-separated (gomobile: strings only).
		out, err = ichorgo.ClusterStatsNodes(e.cfg, e.context, strings.ReplaceAll(e.nodes, ",", "\n"))

		return out, err
	}},
	{name: "pcap-pair", args: "NODEA,NODEB IFACE[,IFACE] FILTER SECONDS", run: func(e env) (string, error) {
		// Captures on both nodes at once, merged into one file (deleted after).
		return pcapPairProbe(e.cfg, e.context, flag.Arg(1), flag.Arg(2), flag.Arg(3), flag.Arg(4)), nil
	}},
	{name: "pcap", args: "NODE IFACE FILTER SECONDS", run: func(e env) (out string, err error) {
		out = pcapProbe(e.cfg, e.context, flag.Arg(1), flag.Arg(2), flag.Arg(3), flag.Arg(4), e.mask)

		return out, err
	}},
	{name: "talos-releases", args: "[VERSION]", run: func(e env) (out string, err error) {
		// The releases of the OS that publishes VERSION (HeimdallOS for -heimdall.N, else Talos).
		if flag.Arg(1) == "" {
			out, err = ichorgo.TalosReleases()
		} else {
			out, err = ichorgo.OSReleases(flag.Arg(1))
		}

		return out, err
	}},
	{name: "update-check", args: "VERSIONS", run: func(e env) (out string, err error) {
		// VERSIONS: one per node, comma-separated (v1.15.0-heimdall.1,v1.15.0-heimdall.2).
		out, err = ichorgo.TalosUpdateCheck(flag.Arg(1))

		return out, err
	}},
	{name: "container-logs", args: "NODE ID [NAMESPACE]", run: func(e env) (out string, err error) {
		// NAMESPACE: k8s.io (the default) or taloscontainers (ID: the ContainerConfig name).
		out, err = ichorgo.ContainerLogs(e.cfg, e.context, flag.Arg(1), flag.Arg(3), flag.Arg(2), 20)

		return out, err
	}},
	{name: "container-follow", args: "NODE ID [NAMESPACE]", run: func(e env) (out string, err error) {
		// Follows for a few seconds and prints only how many lines came.
		l := &lineCounter{done: make(chan string, 1)}
		run := ichorgo.StartContainerLogFollow(e.cfg, e.context, flag.Arg(1), flag.Arg(3), flag.Arg(2), 10, l)

		select {
		case msg := <-l.done:
			out = fmt.Sprintf("ended by itself after %d lines: %q", l.lines.Load(), msg)
		case <-time.After(5 * time.Second):
			run.Cancel()
			out = fmt.Sprintf("%d lines in 5 s, then cancelled: %q", l.lines.Load(), <-l.done)
		}

		return out, err
	}},
	{name: "mounts", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeMounts(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "volumes", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeVolumes(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "disks", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeDisks(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "disk-wipe", args: "NODE DEVICE [fast|zeroes] -yes", run: func(e env) (string, error) {
		// disk-wipe: wipe one disk of the node (talosctl wipe disk). Destroys its data: refused
		// without -yes. zeroes writes the whole disk and can take hours.
		args := flag.Args()[1:]
		if len(args) < 3 || len(args) > 4 || args[len(args)-1] != "-yes" {
			return "", errors.New("disk-wipe NODE DEVICE [fast|zeroes] -yes: it erases the disk")
		}

		method := ""
		if len(args) == 4 {
			method = args[2]
		}

		return "wiped", ichorgo.NodeDiskWipe(e.cfg, e.context, args[0], args[1], method)
	}},
	{name: "usage", args: "NODE PATH DEPTH", run: func(e env) (out string, err error) {
		depth, _ := strconv.Atoi(flag.Arg(3)) //nolint:errcheck
		out, err = ichorgo.NodeDiskUsage(e.cfg, e.context, flag.Arg(1), flag.Arg(2), depth)

		return out, err
	}},
	{name: "resource-types", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.ResourceTypes(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "resource-list", args: "NODE TYPE [NAMESPACE]", run: func(e env) (out string, err error) {
		out, err = ichorgo.ResourceList(e.cfg, e.context, flag.Arg(1), flag.Arg(3), flag.Arg(2))

		return out, err
	}},
	{name: "resource-get", args: "NODE TYPE ID [NAMESPACE]", run: func(e env) (out string, err error) {
		out, err = ichorgo.ResourceGet(e.cfg, e.context, flag.Arg(1), flag.Arg(4), flag.Arg(2), flag.Arg(3))

		return out, err
	}},
	{name: "disk-health", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeDiskHealth(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "node-vms", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeVirtualMachines(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "node-vm-action", args: "NODE VM ACTION [--force]", run: func(e env) (out string, err error) {
		// Runs the action for real (ACTION: start, stop or reboot; --force for stop and reboot).
		out, err = ichorgo.NodeVMAction(e.cfg, e.context, flag.Arg(1), flag.Arg(2), flag.Arg(3), flag.Arg(4) == "--force")

		return out, err
	}},
	{name: "node-vm-logs", args: "NODE VM", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeVMLogs(e.cfg, e.context, flag.Arg(1), flag.Arg(2), 100)

		return out, err
	}},
	{name: "node-vm-screen", args: "NODE VM FILE", run: func(e env) (out string, err error) {
		// Writes the running VM's screen to FILE as a PNG (os:admin).
		img, err := ichorgo.NodeVMScreen(e.cfg, e.context, flag.Arg(1), flag.Arg(2), 0, 0)
		if err != nil {
			return "", err
		}

		if err := os.WriteFile(argPath(flag.Arg(3)), img, 0o600); err != nil {
			return "", err
		}

		return fmt.Sprintf("%d bytes written to %s", len(img), flag.Arg(3)), nil
	}},
	{name: "node-vm-options", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeVMOptions(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "node-vm-draft", args: "NODE FORM.json", run: func(e env) (out string, err error) {
		// Builds and checks the VM from the form file; nothing is applied.
		form, err := os.ReadFile(argPath(flag.Arg(2)))
		if err != nil {
			return "", err
		}

		out, err = ichorgo.NodeVMConfigDraft(e.cfg, e.context, flag.Arg(1), string(form))

		return out, err
	}},
	{name: "node-vm-remove", args: "NODE VM", run: func(e env) (out string, err error) {
		// The draft without the VM; nothing is applied.
		out, err = ichorgo.NodeVMConfigRemove(e.cfg, e.context, flag.Arg(1), flag.Arg(2))

		return out, err
	}},
	{name: "cluster-vms", args: "", run: func(e env) (out string, err error) {
		out, err = ichorgo.ClusterVirtualMachines(e.cfg, e.context)

		return out, err
	}},
	{name: "bgp-peers", args: "", run: func(e env) (out string, err error) {
		out, err = ichorgo.ClusterBGPPeers(e.cfg, e.context)

		return out, err
	}},
	{name: "features", args: "NODE", run: func(e env) (out string, err error) {
		out, err = ichorgo.NodeFeatures(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "support-probe", args: "[NODES]", run: func(e env) (out string, err error) {
		out = supportProbe(e.cfg, e.context, flag.Arg(1))

		return out, err
	}},
	{name: "diagnose", args: "anthropic|openai [MODEL]", run: func(e env) (out string, err error) {
		err = diagnose(e.cfg, e.context, flag.Arg(1), flag.Arg(2))

		return out, err
	}},
	{name: "diagnose-runbook", args: "anthropic|openai [MODEL]", run: func(e env) (out string, err error) {
		return diagnoseRunbook(e, flag.Arg(1), flag.Arg(2))
	}},
	{name: "ai-models", args: "anthropic|openai", run: func(e env) (out string, err error) {
		out, err = ichorgo.AIModels(flag.Arg(1), aiKey(flag.Arg(1)), os.Getenv("ICHOR_AI_BASE_URL"))

		return out, err
	}},
	{name: "health", args: "", run: func(e env) (out string, err error) {
		p := printer{done: make(chan string, 1)}
		ichorgo.StartClusterHealth(e.cfg, e.context, p)

		if msg := <-p.done; msg != "" {
			fail(fmt.Errorf("health check failed: %s", msg))
		}

		fmt.Println("cluster healthy")

		return noOutput, nil
	}},
}
