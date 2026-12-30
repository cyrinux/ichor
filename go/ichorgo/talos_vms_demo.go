package ichorgo

import (
	"encoding/json"
	"fmt"
	"slices"
	"strings"

	"github.com/siderolabs/talos/pkg/machinery/config/configloader"
)

// demoVMHost is the demo node that runs the Talos hypervisor's virtual machines.
const demoVMHost = "demo-worker-1"

// demoNodeVMs is what a demo node answers to NodeVirtualMachines: the first worker runs three
// VMs (one running with two disks and an address, one stopped on purpose, one that should run
// and cannot) and has one content library; the other nodes have none. Everything invented.
func demoNodeVMs(n nodeOverview) nodeVMs {
	out := emptyNodeVMs()
	out.Supported = true

	if n.Hostname != demoVMHost {
		return out
	}

	out.VMs = []talosVM{
		{
			Name: "build-runner", PowerState: "running", WantedPowerState: "running", Stage: "ready", Running: true,
			CPUs: 4, MemoryBytes: 8 << 30, Profile: "",
			Addresses: []string{"198.51.100.21/24"},
			Interfaces: []talosVMInterface{
				{Name: "eth0", MAC: "52:54:00:12:34:01", Addresses: []string{"198.51.100.21/24"}},
			},
			Disks: []talosVMDisk{
				{Name: "cache", Pool: "vm-pool", Volume: "build-runner-cache", Format: "qcow2", SizeBytes: 100 << 30, Phase: "ready"},
				{Name: "root", Pool: "vm-pool", Volume: "build-runner-root", Format: "qcow2", SizeBytes: 40 << 30, Phase: "ready"},
			},
		},
		{
			Name: "legacy-app", PowerState: "stopped", WantedPowerState: "stopped", Stage: "ready",
			CPUs: 2, MemoryBytes: 4 << 30, Profile: "",
			Addresses: []string{}, Interfaces: []talosVMInterface{},
			Disks: []talosVMDisk{
				{Name: "root", Pool: "vm-pool", Volume: "legacy-app-root", Format: "raw", SizeBytes: 20 << 30, Phase: "ready"},
			},
		},
		{
			Name: "test-desktop", PowerState: "stopped", WantedPowerState: "running", Stage: "error",
			Error: `disk "root": image "desktop.qcow2" not found in content library "images"`,
			CPUs:  2, MemoryBytes: 4 << 30, Profile: "",
			Addresses: []string{}, Interfaces: []talosVMInterface{},
			Disks: []talosVMDisk{
				{
					Name: "root", Pool: "vm-pool", Volume: "test-desktop-root", Format: "qcow2", SizeBytes: 32 << 30, Phase: "notReady",
					Error: `image "desktop.qcow2" not found in content library "images"`,
				},
			},
		},
	}
	out.Libraries = []contentLibrary{{Name: "images", Path: "/var/mnt/vm-images", Phase: "ready"}}
	out.Problems = vmProblemsOf(n.Node, out.VMs)

	return learnVMNames(out)
}

// demoClusterVMs is ClusterVirtualMachines for the demo cluster.
func demoClusterVMs(configYAML, contextName string) (string, error) {
	name, _, err := resolveContext(configYAML, contextName)
	if err != nil {
		return "", err
	}

	nodes := demoNodes()
	result := nodeReadings[nodeVMsEntry]{Context: name, Nodes: make([]nodeVMsEntry, 0, len(nodes))}

	for _, n := range nodes {
		result.Nodes = append(result.Nodes, nodeVMsEntry{Node: n.Node, Hostname: n.Hostname, nodeVMs: demoNodeVMs(n)})
	}

	return toJSON(result)
}

// demoVMBootLog is the canned serial log of a demo VM: a short, invented Linux boot up to the
// login prompt.
var demoVMBootLog = []string{
	"SeaBIOS (version 1.16.3)",
	"Booting from Hard Disk...",
	"[    0.000000] Linux version 6.12.8 (builder@example) #1 SMP PREEMPT_DYNAMIC",
	"[    0.000000] Command line: console=ttyS0,115200 root=/dev/vda2 ro",
	"[    0.412233] virtio_blk virtio1: [vda] 83886080 512-byte logical blocks (42.9 GB/40.0 GiB)",
	"[    0.689120] EXT4-fs (vda2): mounted filesystem with ordered data mode",
	"[    1.204511] systemd[1]: Detected virtualization kvm.",
	"[  OK  ] Reached target network-online.target - Network is Online.",
	"[  OK  ] Started ssh.service - OpenBSD Secure Shell server.",
	"[  OK  ] Reached target multi-user.target - Multi-User System.",
	"",
	"Debian GNU/Linux 13 %s ttyS0",
	"",
	"%s login: ",
}

// demoVMLogs is NodeVMLogs for the demo cluster: the canned boot log of one of the node's
// demo VMs, its last tail lines.
func demoVMLogs(n nodeOverview, vm string, tail int) (string, error) {
	known := false

	for _, v := range demoNodeVMs(n).VMs {
		known = known || v.Name == vm
	}

	if !known {
		return "", errTalosVMUnknown(vm)
	}

	t := newTailLines(clampTail(tail))

	for _, line := range demoVMBootLog {
		if strings.Contains(line, "%s") {
			line = fmt.Sprintf(line, vm)
		}

		t.write([]byte(line + "\n"))
	}

	return toJSON(t.result())
}

// demoVMHostConfig is the hypervisor part of the VM host's demo machine config: the pool and
// the content library its VMs use, and the three VMs of demoNodeVMs as documents, so the New
// and Edit sheets have something to start from. Everything invented.
const demoVMHostConfig = `---
apiVersion: v1alpha1
kind: UserVolumeConfig
name: vm-pool
provisioning:
  diskSelector:
    match: disk.transport == "nvme" && !system_disk
  minSize: 200GiB
---
apiVersion: v1alpha1
kind: UserVolumeConfig
name: vm-images
provisioning:
  diskSelector:
    match: disk.transport == "sata" && !system_disk
  minSize: 20GiB
---
apiVersion: v1alpha1
kind: StoragePoolConfig
name: vm-pool
volume:
  name: vm-pool
---
apiVersion: v1alpha1
kind: ContentLibraryConfig
name: images
backing:
  volume: vm-images
---
apiVersion: v1alpha1
kind: VirtualMachineConfig
name: build-runner
powerState: running
cpu:
  count: 4
memory:
  size: 8GiB
firmware:
  type: uefi
disks:
  - name: cache
    pool: vm-pool
    size: 100GiB
    provision:
      blank: {}
  - name: root
    pool: vm-pool
    size: 40GiB
    bootOrder: 1
    provision:
      fromImage:
        library: images
        file: debian-13-generic.qcow2
networking:
  interfaces:
    - name: eth0
      link: eth0
console:
  serial:
    enabled: true
---
apiVersion: v1alpha1
kind: VirtualMachineConfig
name: legacy-app
powerState: stopped
cpu:
  count: 2
memory:
  size: 4GiB
firmware:
  type: bios
disks:
  - name: root
    pool: vm-pool
    size: 20GiB
    format: raw
    provision:
      blank: {}
---
apiVersion: v1alpha1
kind: VirtualMachineConfig
name: test-desktop
powerState: running
cpu:
  count: 2
memory:
  size: 4GiB
firmware:
  type: uefi
disks:
  - name: root
    pool: vm-pool
    size: 32GiB
    provision:
      fromImage:
        library: images
        file: desktop.qcow2
`

// demoLibraryFiles are the files of the demo VM host's content library.
var demoLibraryFiles = map[string][]string{"images": {"debian-13-generic.qcow2", "ubuntu-24.04-live-server.iso"}}

// demoVMOptionsInputs is what NodeVMOptions and the drafts read on a demo node: its sample
// config, the demo links, its CPUs and memory, and the VM host's library files.
func demoVMOptionsInputs(configYAML, contextName, node string) (vmOptionsInputs, error) {
	nodes := demoNodes()

	index := slices.IndexFunc(nodes, func(n nodeOverview) bool { return n.Node == node })
	if index < 0 {
		return vmOptionsInputs{}, errVMDemoNode
	}

	n := nodes[index]

	text, err := demoRead("NodeMachineConfig", configYAML, contextName, node)
	if err != nil {
		return vmOptionsInputs{}, err
	}

	provider, err := configloader.NewFromBytes([]byte(text))
	if err != nil {
		return vmOptionsInputs{}, fmt.Errorf("read the demo machine config: %w", err)
	}

	in := vmOptionsInputs{
		provider: provider, libraryFiles: map[string][]string{},
		totals: vmHostTotals{CPUs: int64(n.CPUCount), MemoryBytes: int64(n.MemTotal)}, //nolint:gosec // demo sizes
	}

	if network, err := demoRead("NodeNetwork", configYAML, contextName, node); err == nil {
		var parsed nodeNetwork
		if json.Unmarshal([]byte(network), &parsed) == nil {
			in.links = parsed.Links
		}
	}

	if n.Hostname == demoVMHost {
		in.libraryFiles = demoLibraryFiles
	}

	return in, nil
}
