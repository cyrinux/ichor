package ichorgo

import (
	"context"
	"errors"
	"fmt"
	"slices"
	"sort"
	"strings"

	"github.com/cosi-project/runtime/pkg/resource"
	"github.com/cosi-project/runtime/pkg/safe"
	machineapi "github.com/siderolabs/talos/pkg/machinery/api/machine"
	talosconfig "github.com/siderolabs/talos/pkg/machinery/config"
	"github.com/siderolabs/talos/pkg/machinery/config/configloader"
	"github.com/siderolabs/talos/pkg/machinery/config/container"
	"github.com/siderolabs/talos/pkg/machinery/config/encoder"
	"github.com/siderolabs/talos/pkg/machinery/config/types/hypervisor"
	"github.com/siderolabs/talos/pkg/machinery/resources/network"
	"google.golang.org/protobuf/types/known/emptypb"
)

// Creating, editing and removing a Talos virtual machine (Talos 1.15) is a machine config
// change: a VM is a VirtualMachineConfig document of the node's config. These calls build the
// document from the apps' short form, check it with the machinery's validation against the
// node's whole config, and return the node's draft config for the machine config editor,
// which shows the diff and applies it in try mode with an automatic revert
// (MachineConfigPreview → StartConfigTry). Nothing here applies anything. They read the full
// config, secrets included, so they need os:admin like the editor; only redacted text leaves
// Go.

const (
	vmLinkPhysical = "physical"
	vmLinkBridge   = "bridge"
	vmLinkKindBr   = "bridge" // LinkStatus kind of a Linux bridge
	vmLinkEther    = "ether"
)

// vmOptions is what the New and Edit sheets offer (NodeVMOptions).
type vmOptions struct {
	Pools     []vmPoolOption    `json:"pools"`
	Libraries []vmLibraryOption `json:"libraries"`
	Links     []vmLinkOption    `json:"links"`
	Profiles  []string          `json:"profiles"`
	// CPUs and MemoryBytes are the node's totals, 0 when they could not be read.
	CPUs        int64    `json:"cpus"`
	MemoryBytes int64    `json:"memoryBytes"`
	Existing    []string `json:"existing"`
	// Forms are the existing VMs as the form shows them, by name, for the Edit sheet.
	Forms map[string]vmForm `json:"forms"`
}

type vmPoolOption struct {
	Name string `json:"name"`
}

type vmLibraryOption struct {
	Name   string   `json:"name"`
	Images []string `json:"images"`
}

type vmLinkOption struct {
	Name string `json:"name"`
	Kind string `json:"kind"` // physical or bridge
}

// vmConfigDraft is NodeVMConfigDraft's answer. With problems there is no draft.
type vmConfigDraft struct {
	Document    string   `json:"document"`
	Draft       string   `json:"draft"`
	Same        bool     `json:"same"`
	NeedsReboot bool     `json:"needsReboot"`
	Edit        bool     `json:"edit"` // the VM exists: the document replaces it
	Problems    []string `json:"problems"`
}

// vmConfigRemoval is NodeVMConfigRemove's answer.
type vmConfigRemoval struct {
	Draft       string   `json:"draft"`
	NeedsReboot bool     `json:"needsReboot"`
	Notes       []string `json:"notes"`
}

// vmOptionsInputs is what NodeVMOptions reads from a node (or the demo).
type vmOptionsInputs struct {
	provider     talosconfig.Provider
	links        []linkInfo
	totals       vmHostTotals
	libraryFiles map[string][]string // library name -> files found in it
}

// NodeVMOptions returns what node offers a new or edited Talos virtual machine (os:admin):
// {"pools":[{"name"}],"libraries":[{"name","images":[file]}],"links":[{"name","kind"}],
// "profiles":[name],"cpus","memoryBytes","existing":[vm],"forms":{vm: form}}. kind is
// physical or bridge; cpus and memoryBytes are the node's totals (0 when unknown); forms are
// the existing VMs in NodeVMConfigDraft's form shape. The demo cluster answers with samples.
func NodeVMOptions(configYAML, contextName, node string) (out string, err error) {
	defer maskResult(&out, &err)

	contextName, node = unmaskTarget(configYAML, contextName, node)

	if isTalosDemoContext(configYAML, contextName) {
		in, err := demoVMOptionsInputs(configYAML, contextName, node)
		if err != nil {
			return "", err
		}

		return toJSON(buildVMOptions(in))
	}

	return withNodeSession(configYAML, contextName, node, configPreviewTimeout, func(ctx context.Context, s *session) (string, error) {
		snap, err := nodeConfigApplier{s, node}.current(ctx)
		if err != nil {
			return "", err
		}

		provider, err := configloader.NewFromBytes([]byte(snap.plain))
		if err != nil {
			return "", fmt.Errorf("read machine config: %w", err)
		}

		in := vmOptionsInputs{provider: provider, totals: readVMHostTotals(ctx, s), libraryFiles: readLibraryFiles(ctx, s)}

		if links, err := safe.StateListAll[*network.LinkStatus](ctx, s.client.State()); err == nil {
			in.links = mapLinks(safe.ToSlice(links, identity))
		}

		return toJSON(buildVMOptions(in))
	})
}

// NodeVMConfigDraft builds a Talos virtual machine from formJSON ({"name","cpus","memoryMiB",
// "profile","powerState","disks":[{"name","pool","sizeGiB","format","blank","image":
// "library/file"}],"interfaces":[{"name","link","attachment":"bridge|macvtap"}],
// "serialConsole"}) and returns {"document","draft","same","needsReboot","edit","problems"}:
// the VirtualMachineConfig document, and node's whole config with it (redacted) for the
// editor's review → try chain, checked by the machinery against the node's config. A name the
// config already has is an edit: the document replaces that VM, keeping what the form does
// not show. With problems (an undeclared pool, a disk that would shrink, more CPUs or memory
// than the node has, no storage pool at all) there is no draft. os:admin; refused in
// privacy mode. The demo cluster drafts but cannot apply.
func NodeVMConfigDraft(configYAML, contextName, node, formJSON string) (out string, err error) {
	defer maskResult(&out, &err)

	contextName, node = unmaskTarget(configYAML, contextName, node)

	if privacy.isEnabled() {
		return "", errConfigPrivacy
	}

	form, err := parseVMForm(formJSON)
	if err != nil {
		return "", err
	}

	return onVMConfig(configYAML, contextName, node, func(ctx context.Context, a configApplier, totals vmHostTotals) (string, error) {
		res, err := draftVMConfig(ctx, a, form, totals)
		if err != nil {
			return "", err
		}

		return toJSON(res)
	})
}

// NodeVMConfigRemove returns node's config without the Talos virtual machine vm, for the
// editor's review: {"draft","needsReboot","notes"}. The notes carry upstream's warning that
// the VM's disk volumes are never deleted. os:admin; refused in privacy mode.
func NodeVMConfigRemove(configYAML, contextName, node, vm string) (out string, err error) {
	defer maskResult(&out, &err)

	contextName, node = unmaskTarget(configYAML, contextName, node)

	if privacy.isEnabled() {
		return "", errConfigPrivacy
	}

	vm = strings.TrimSpace(vm)

	return onVMConfig(configYAML, contextName, node, func(ctx context.Context, a configApplier, _ vmHostTotals) (string, error) {
		res, err := removeVMConfig(ctx, a, vm)
		if err != nil {
			return "", err
		}

		return toJSON(res)
	})
}

// onVMConfig runs fn on node's config: the demo's sample, or the node's own.
func onVMConfig(configYAML, contextName, node string, fn func(context.Context, configApplier, vmHostTotals) (string, error)) (string, error) {
	if isTalosDemoContext(configYAML, contextName) {
		in, err := demoVMOptionsInputs(configYAML, contextName, node)
		if err != nil {
			return "", err
		}

		text, err := in.provider.EncodeString(encoder.WithComments(encoder.CommentsDisabled))
		if err != nil {
			return "", err
		}

		return fn(context.Background(), demoConfigApplier{text}, in.totals)
	}

	return withNodeSession(configYAML, contextName, node, configPreviewTimeout, func(ctx context.Context, s *session) (string, error) {
		return fn(ctx, nodeConfigApplier{s, node}, readVMHostTotals(ctx, s))
	})
}

func draftVMConfig(ctx context.Context, a configApplier, form vmForm, totals vmHostTotals) (vmConfigDraft, error) {
	snap, provider, err := currentProvider(ctx, a)
	if err != nil {
		return vmConfigDraft{}, err
	}

	old, _ := vmDocument(provider, form.Name)
	doc, problems := buildVMDocument(form, old)
	problems = append(problems, vmHostProblems(form, provider, totals)...)

	out := vmConfigDraft{Edit: old != nil}

	if out.Document, err = encodeVMDocument(doc); err != nil {
		return vmConfigDraft{}, err
	}

	c, err := withVMDocument(provider, doc, "")
	if err != nil {
		problems = append(problems, err.Error())
	} else {
		problems = append(problems, vmDocProblems(doc, c)...)
	}

	out.Problems = uniqueAliases(problems)
	if len(out.Problems) > 0 {
		return out, nil
	}

	out.Draft, out.Same, out.NeedsReboot, err = vmDraftOf(ctx, a, snap, c)

	return out, err
}

func removeVMConfig(ctx context.Context, a configApplier, vm string) (vmConfigRemoval, error) {
	snap, provider, err := currentProvider(ctx, a)
	if err != nil {
		return vmConfigRemoval{}, err
	}

	if old, _ := vmDocument(provider, vm); old == nil {
		return vmConfigRemoval{}, fmt.Errorf("%w: %s", errVMUnknown, vm)
	}

	c, err := withVMDocument(provider, nil, vm)
	if err != nil {
		return vmConfigRemoval{}, err
	}

	out := vmConfigRemoval{Notes: []string{
		fmt.Sprintf("the disk volumes of %s stay on their storage pool: Talos never deletes them", vm),
	}}

	out.Draft, _, out.NeedsReboot, err = vmDraftOf(ctx, a, snap, c)

	return out, err
}

func currentProvider(ctx context.Context, a configApplier) (configSnapshot, talosconfig.Provider, error) {
	snap, err := a.current(ctx)
	if err != nil {
		return configSnapshot{}, nil, err
	}

	provider, err := configloader.NewFromBytes([]byte(snap.plain))
	if err != nil {
		return configSnapshot{}, nil, fmt.Errorf("read machine config: %w", err)
	}

	return snap, provider, nil
}

// vmDraftOf is c as the editor's draft (redacted), whether it is the node's config already,
// and whether the node says applying it needs a reboot (a dry run).
func vmDraftOf(ctx context.Context, a configApplier, snap configSnapshot, c *container.Container) (string, bool, bool, error) {
	after, err := c.RedactSecrets(redacted).EncodeString(encoder.WithComments(encoder.CommentsDisabled))
	if err != nil {
		return "", false, false, fmt.Errorf("encode machine config: %w", err)
	}

	if strings.TrimSpace(after) == strings.TrimSpace(snap.redacted) {
		return after, true, false, nil
	}

	data, err := c.Bytes()
	if err != nil {
		return "", false, false, fmt.Errorf("encode machine config: %w", err)
	}

	result, err := a.apply(ctx, data, machineapi.ApplyConfigurationRequest_AUTO, true, 0)
	if err != nil {
		return "", false, false, err
	}

	return after, false, needsReboot(result), nil
}

func buildVMOptions(in vmOptionsInputs) vmOptions {
	out := vmOptions{
		Pools: []vmPoolOption{}, Libraries: []vmLibraryOption{}, Links: []vmLinkOption{},
		Profiles: vmProfiles(in.provider), CPUs: in.totals.CPUs, MemoryBytes: in.totals.MemoryBytes,
		Existing: []string{}, Forms: map[string]vmForm{},
	}

	for _, p := range in.provider.StoragePoolConfigs() {
		out.Pools = append(out.Pools, vmPoolOption{Name: p.Name()})
	}

	sort.Slice(out.Pools, func(i, j int) bool { return out.Pools[i].Name < out.Pools[j].Name })

	images := map[string][]string{}
	for _, l := range in.provider.ContentLibraryConfigs() {
		images[l.Name()] = nil
	}

	for name, files := range in.libraryFiles {
		images[name] = append(images[name], files...)
	}

	for _, doc := range in.provider.Documents() {
		vm, ok := doc.(*hypervisor.VirtualMachineConfigV1Alpha1)
		if !ok {
			continue
		}

		out.Existing = append(out.Existing, vm.Name())
		out.Forms[vm.Name()] = vmFormOf(vm)
		privacy.learnHost(vm.Name(), vmHostRole)

		for _, d := range vm.DisksConfig {
			if from := d.ProvisionConfig.FromImageConfig; from != nil {
				images[from.ImageLibrary] = append(images[from.ImageLibrary], from.ImageFile)
			}
		}
	}

	sort.Strings(out.Existing)

	for name, files := range images {
		slices.Sort(files)
		out.Libraries = append(out.Libraries, vmLibraryOption{Name: name, Images: append([]string{}, slices.Compact(files)...)})
	}

	sort.Slice(out.Libraries, func(i, j int) bool { return out.Libraries[i].Name < out.Libraries[j].Name })

	out.Links = vmLinkOptions(in.links)

	return out
}

// vmLinkOptions are the links a VM interface can attach to: the node's bridges and physical
// Ethernet links (CNI plumbing, bonds' members and the like are left out).
func vmLinkOptions(links []linkInfo) []vmLinkOption {
	out := []vmLinkOption{}

	for _, l := range links {
		switch {
		case l.Virtual:
		case l.Kind == vmLinkKindBr:
			out = append(out, vmLinkOption{Name: l.Name, Kind: vmLinkBridge})
		case l.Kind == "" && l.Type == vmLinkEther:
			out = append(out, vmLinkOption{Name: l.Name, Kind: vmLinkPhysical})
		}
	}

	sort.Slice(out, func(i, j int) bool { return out[i].Name < out[j].Name })

	return out
}

// readVMHostTotals reads the node's CPU count and memory; best effort (0 when unknown).
func readVMHostTotals(ctx context.Context, s *session) vmHostTotals {
	const kib = 1024

	var out vmHostTotals

	if stat, err := s.client.MachineService().SystemStat(ctx, &emptypb.Empty{}); err == nil {
		out.CPUs = int64(len(first(stat.GetMessages()).GetCpu()))
	}

	if mem, err := s.client.Memory(ctx); err == nil {
		out.MemoryBytes = int64(first(mem.GetMessages()).GetMeminfo().GetMemtotal() * kib) //nolint:gosec // a node's memory
	}

	return out
}

// readLibraryFiles lists the files of each content library the node reports
// (ContentLibraryStatuses), by library name; best effort.
func readLibraryFiles(ctx context.Context, s *session) map[string][]string {
	out := map[string][]string{}

	items, err := s.client.State().List(ctx, resource.NewMetadata(hypervisorNamespace, contentLibraryStatusType, "", resource.VersionUndefined))
	if err != nil {
		return out
	}

	for name, spec := range specsByID(vmSectionLibraries, items.Items, map[string]string{}) {
		dir := specString(spec, "path")
		if dir == "" {
			continue
		}

		listCtx, cancel := context.WithTimeout(ctx, nodeFilesTimeout)
		listing, err := listNodeDir(listCtx, s, dir)

		cancel()

		if err != nil {
			continue
		}

		for _, e := range listing.Entries {
			if e.Type == nodeFileTypeFile {
				out[name] = append(out[name], e.Name)
			}
		}
	}

	return out
}

// errVMDemoNode: the demo's node lookup failed.
var errVMDemoNode = errors.New("node is not part of the demo cluster")
