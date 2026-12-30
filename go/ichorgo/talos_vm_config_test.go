package ichorgo

import (
	"context"
	"encoding/json"
	"errors"
	"slices"
	"strings"
	"testing"

	"github.com/siderolabs/talos/pkg/machinery/config/configloader"
)

// vmTestBase is an invented node config: one pool, one content library, no VM.
const vmTestBase = `version: v1alpha1
machine:
  type: worker
  install:
    disk: /dev/sda
cluster:
  clusterName: example
  controlPlane:
    endpoint: https://192.0.2.10:6443
---
apiVersion: v1alpha1
kind: UserVolumeConfig
name: vm-data
provisioning:
  diskSelector:
    match: '!system_disk'
  minSize: 50GiB
---
apiVersion: v1alpha1
kind: StoragePoolConfig
name: pool1
volume:
  name: vm-data
---
apiVersion: v1alpha1
kind: UserVolumeConfig
name: vm-images
provisioning:
  diskSelector:
    match: disk.transport == "sata"
  minSize: 10GiB
---
apiVersion: v1alpha1
kind: ContentLibraryConfig
name: images
backing:
  volume: vm-images
`

// vmTestExisting adds vm1 (bios firmware, a 20 GiB boot disk, a pinned MAC) to vmTestBase.
const vmTestExisting = vmTestBase + `---
apiVersion: v1alpha1
kind: VirtualMachineConfig
name: vm1
powerState: running
cpu:
  count: 2
memory:
  size: 2GiB
firmware:
  type: bios
disks:
  - name: system
    pool: pool1
    size: 20GiB
    bootOrder: 1
    provision:
      fromImage:
        library: images
        file: guest.qcow2
networking:
  interfaces:
    - name: net0
      link: eth0
      hardwareAddr: 52:54:00:aa:bb:01
`

// vmTestNoPool is a node config without a storage pool.
const vmTestNoPool = `version: v1alpha1
machine:
  type: worker
cluster:
  clusterName: example
`

func canonicalVMTestConfig(t *testing.T, text string) string {
	t.Helper()

	canonical, err := canonicalConfig(text)
	if err != nil {
		t.Fatalf("test config: %v", err)
	}

	return canonical
}

func TestVMConfigDraft(t *testing.T) {
	totals := vmHostTotals{CPUs: 8, MemoryBytes: 16 << 30}

	tests := []struct {
		name, base, form string
		edit             bool
		wantDoc          []string // in the document
		notDoc           []string
		wantProblem      string // "" = no problem, a draft
	}{
		{name: "minimal", base: vmTestBase, form: `{"name":"vm2","cpus":1,"memoryMiB":512}`,
			wantDoc: []string{"kind: VirtualMachineConfig", "name: vm2", "count: 1", "powerState: running", "type: uefi"}},
		{name: "blank disk", base: vmTestBase,
			form:    `{"name":"vm2","cpus":2,"memoryMiB":2048,"disks":[{"name":"data","pool":"pool1","sizeGiB":100,"blank":true}]}`,
			wantDoc: []string{"name: data", "pool: pool1", "blank: {}"}},
		{name: "image disk", base: vmTestBase,
			form:    `{"name":"vm2","cpus":2,"memoryMiB":2048,"disks":[{"name":"system","pool":"pool1","sizeGiB":20,"format":"raw","image":"images/guest.qcow2"}]}`,
			wantDoc: []string{"library: images", "file: guest.qcow2", "format: raw"}},
		{name: "iso is a cdrom", base: vmTestBase,
			form:    `{"name":"vm2","cpus":2,"memoryMiB":2048,"disks":[{"name":"install","pool":"pool1","sizeGiB":5,"image":"images/installer.iso"}]}`,
			wantDoc: []string{"type: cdrom", "file: installer.iso"}, notDoc: []string{"size: 5"}},
		{name: "bridge", base: vmTestBase,
			form:    `{"name":"vm2","cpus":1,"memoryMiB":512,"interfaces":[{"name":"net1","link":"br0","attachment":"bridge"}],"serialConsole":true}`,
			wantDoc: []string{"link: br0", "attachment: bridge", "enabled: true"}},
		{name: "stopped", base: vmTestBase, form: `{"name":"vm2","cpus":1,"memoryMiB":512,"powerState":"stopped"}`,
			wantDoc: []string{"powerState: stopped"}},
		{name: "edit keeps what the form does not show", base: vmTestExisting, edit: true,
			form:    `{"name":"vm1","cpus":4,"memoryMiB":4096,"disks":[{"name":"system","pool":"pool1","sizeGiB":30,"image":"images/guest.qcow2"}],"interfaces":[{"name":"net0","link":"eth1"}]}`,
			wantDoc: []string{"count: 4", "type: bios", "bootOrder: 1", "hardwareAddr: 52:54:00:aa:bb:01", "link: eth1", "size: 30GiB"}},
		{name: "invalid pool", base: vmTestBase,
			form:        `{"name":"vm2","cpus":1,"memoryMiB":512,"disks":[{"name":"data","pool":"nope","sizeGiB":10,"blank":true}]}`,
			wantProblem: `no StoragePoolConfig document declares storage pool "nope"`},
		{name: "no pool on the node", base: vmTestNoPool, form: `{"name":"vm2","cpus":1,"memoryMiB":512}`,
			wantProblem: "declares no storage pool"},
		{name: "shrink", base: vmTestExisting, edit: true,
			form:        `{"name":"vm1","cpus":2,"memoryMiB":2048,"disks":[{"name":"system","pool":"pool1","sizeGiB":10,"image":"images/guest.qcow2"}]}`,
			wantProblem: "a disk cannot shrink"},
		{name: "too many CPUs", base: vmTestBase, form: `{"name":"vm2","cpus":16,"memoryMiB":512}`,
			wantProblem: "16 CPUs is more than the node has (8)"},
		{name: "too much memory", base: vmTestBase, form: `{"name":"vm2","cpus":1,"memoryMiB":32768}`,
			wantProblem: "more than the node has (16 GiB)"},
		{name: "no CPU", base: vmTestBase, form: `{"name":"vm2","cpus":0,"memoryMiB":512}`,
			wantProblem: "at least one CPU"},
		{name: "unknown profile", base: vmTestBase, form: `{"name":"vm2","cpus":1,"memoryMiB":512,"profile":"fast"}`,
			wantProblem: `profile "fast"`},
		{name: "bad name", base: vmTestBase, form: `{"name":"Bad_Name","cpus":1,"memoryMiB":512}`,
			wantProblem: "can only contain"},
		{name: "duplicate disk", base: vmTestBase,
			form:        `{"name":"vm2","cpus":1,"memoryMiB":512,"disks":[{"name":"d","pool":"pool1","sizeGiB":1},{"name":"d","pool":"pool1","sizeGiB":1}]}`,
			wantProblem: `duplicate disk name "d"`},
		{name: "bad format", base: vmTestBase,
			form:        `{"name":"vm2","cpus":1,"memoryMiB":512,"disks":[{"name":"d","pool":"pool1","sizeGiB":1,"format":"vmdk"}]}`,
			wantProblem: `format "vmdk"`},
		{name: "image without library", base: vmTestBase,
			form:        `{"name":"vm2","cpus":1,"memoryMiB":512,"disks":[{"name":"d","pool":"pool1","sizeGiB":1,"image":"guest.qcow2"}]}`,
			wantProblem: "library/file"},
		{name: "bad attachment", base: vmTestBase,
			form:        `{"name":"vm2","cpus":1,"memoryMiB":512,"interfaces":[{"name":"n","link":"eth0","attachment":"tap"}]}`,
			wantProblem: `attachment "tap"`},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			form, err := parseVMForm(tc.form)
			if err != nil {
				t.Fatal(err)
			}

			res, err := draftVMConfig(context.Background(), demoConfigApplier{canonicalVMTestConfig(t, tc.base)}, form, totals)
			if err != nil {
				t.Fatal(err)
			}

			if res.Edit != tc.edit {
				t.Errorf("edit = %v", res.Edit)
			}

			if tc.wantProblem != "" {
				if res.Draft != "" || !slices.ContainsFunc(res.Problems, func(p string) bool { return strings.Contains(p, tc.wantProblem) }) {
					t.Fatalf("want problem %q and no draft, got %q, draft %d bytes", tc.wantProblem, res.Problems, len(res.Draft))
				}

				return
			}

			if len(res.Problems) > 0 || res.Draft == "" || res.Same {
				t.Fatalf("problems %q, draft %d bytes, same %v", res.Problems, len(res.Draft), res.Same)
			}

			for _, want := range tc.wantDoc {
				if !strings.Contains(res.Document, want) {
					t.Errorf("document lacks %q:\n%s", want, res.Document)
				}
			}

			for _, not := range tc.notDoc {
				if strings.Contains(res.Document, not) {
					t.Errorf("document has %q:\n%s", not, res.Document)
				}
			}

			checkVMDraft(t, res.Draft, form.Name)
		})
	}
}

// checkVMDraft: the draft loads, keeps the node's other documents and holds vm once.
func checkVMDraft(t *testing.T, draft, vm string) {
	t.Helper()

	provider, err := configloader.NewFromBytes([]byte(draft))
	if err != nil {
		t.Fatalf("draft does not load: %v", err)
	}

	if len(provider.StoragePoolConfigs()) != 1 || len(provider.ContentLibraryConfigs()) != 1 {
		t.Errorf("draft lost documents:\n%s", draft)
	}

	count := 0

	for _, v := range provider.VirtualMachineConfigs() {
		if v.Name() == vm {
			count++
		}
	}

	if count != 1 {
		t.Errorf("draft has %s %d times", vm, count)
	}
}

func TestVMConfigDraftUnknownField(t *testing.T) {
	if _, err := parseVMForm(`{"name":"vm2","cpu":1}`); err == nil {
		t.Fatal("an unknown field must be refused")
	}
}

func TestVMConfigRemove(t *testing.T) {
	a := demoConfigApplier{canonicalVMTestConfig(t, vmTestExisting)}

	res, err := removeVMConfig(context.Background(), a, "vm1")
	if err != nil {
		t.Fatal(err)
	}

	if strings.Contains(res.Draft, "VirtualMachineConfig") || !strings.Contains(res.Draft, "StoragePoolConfig") {
		t.Errorf("draft:\n%s", res.Draft)
	}

	if len(res.Notes) != 1 || !strings.Contains(res.Notes[0], "never deletes") {
		t.Errorf("notes = %q", res.Notes)
	}

	if _, err := removeVMConfig(context.Background(), a, "vm9"); !errors.Is(err, errVMUnknown) {
		t.Errorf("unknown VM: %v", err)
	}
}

func TestVMConfigOptions(t *testing.T) {
	provider, err := configloader.NewFromBytes([]byte(vmTestExisting))
	if err != nil {
		t.Fatal(err)
	}

	got := buildVMOptions(vmOptionsInputs{
		provider: provider,
		links: []linkInfo{
			{Name: "eth0", Type: "ether"}, {Name: "br0", Type: "ether", Kind: "bridge"},
			{Name: "bond0", Type: "ether", Kind: "bond"}, {Name: "lxc12", Type: "ether", Kind: "veth", Virtual: true},
			{Name: "lo", Type: "loopback"},
		},
		totals:       vmHostTotals{CPUs: 8, MemoryBytes: 16 << 30},
		libraryFiles: map[string][]string{"images": {"installer.iso", "guest.qcow2"}},
	})

	if len(got.Pools) != 1 || got.Pools[0].Name != "pool1" {
		t.Errorf("pools = %+v", got.Pools)
	}

	if len(got.Libraries) != 1 || !slices.Equal(got.Libraries[0].Images, []string{"guest.qcow2", "installer.iso"}) {
		t.Errorf("libraries = %+v", got.Libraries)
	}

	if !slices.Equal(got.Links, []vmLinkOption{{Name: "br0", Kind: "bridge"}, {Name: "eth0", Kind: "physical"}}) {
		t.Errorf("links = %+v", got.Links)
	}

	if !slices.Contains(got.Profiles, "host") || got.CPUs != 8 || got.MemoryBytes != 16<<30 {
		t.Errorf("profiles %q, cpus %d, memory %d", got.Profiles, got.CPUs, got.MemoryBytes)
	}

	form, ok := got.Forms["vm1"]
	if !slices.Equal(got.Existing, []string{"vm1"}) || !ok || form.CPUs != 2 || form.MemoryMiB != 2048 ||
		len(form.Disks) != 1 || form.Disks[0].Image != "images/guest.qcow2" || form.Disks[0].SizeGiB != 20 {
		t.Errorf("existing %q, form %+v", got.Existing, form)
	}
}

func TestVMConfigDemo(t *testing.T) {
	demo := demoConfigForTest(t)

	var host string

	for _, n := range demoNodes() {
		if n.Hostname == demoVMHost {
			host = n.Node
		}
	}

	out, err := NodeVMOptions(demo, "", host)
	if err != nil {
		t.Fatal(err)
	}

	var opts vmOptions
	if err := json.Unmarshal([]byte(out), &opts); err != nil || len(opts.Pools) != 1 || len(opts.Existing) != 3 || len(opts.Links) == 0 {
		t.Fatalf("options: %s %v", out, err)
	}

	out, err = NodeVMConfigDraft(demo, "", host, `{"name":"web","cpus":2,"memoryMiB":2048,"disks":[{"name":"root","pool":"vm-pool","sizeGiB":20,"image":"images/debian-13-generic.qcow2"}]}`)
	if err != nil {
		t.Fatal(err)
	}

	var draft vmConfigDraft
	if err := json.Unmarshal([]byte(out), &draft); err != nil || len(draft.Problems) > 0 || !strings.Contains(draft.Draft, "name: web") {
		t.Fatalf("draft: %s %v", out, err)
	}

	out, err = NodeVMConfigDraft(demo, "", host, `{"name":"web","cpus":2,"memoryMiB":2048,"disks":[{"name":"root","pool":"elsewhere","sizeGiB":20}]}`)
	if err != nil || !strings.Contains(out, "elsewhere") || strings.Contains(out, `"draft":"version`) {
		t.Fatalf("undeclared pool: %s %v", out, err)
	}

	if out, err := NodeVMConfigRemove(demo, "", host, "legacy-app"); err != nil || !strings.Contains(out, "never deletes") {
		t.Fatalf("remove: %s %v", out, err)
	}

	SetPrivacyMask(true, "")
	t.Cleanup(func() { SetPrivacyMask(false, "") })

	if _, err := NodeVMConfigDraft(demo, "", host, `{"name":"web"}`); err == nil || err.Error() != errConfigPrivacy.Error() {
		t.Errorf("privacy mode: %v", err)
	}
}
