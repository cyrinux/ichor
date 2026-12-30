package ichorgo

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"slices"
	"strings"

	"github.com/dustin/go-humanize"
	talosconfig "github.com/siderolabs/talos/pkg/machinery/config"
	cfgdoc "github.com/siderolabs/talos/pkg/machinery/config/config"
	"github.com/siderolabs/talos/pkg/machinery/config/container"
	"github.com/siderolabs/talos/pkg/machinery/config/encoder"
	"github.com/siderolabs/talos/pkg/machinery/config/types/hypervisor"
	"github.com/siderolabs/talos/pkg/machinery/config/types/meta"
	"github.com/siderolabs/talos/pkg/machinery/hypervisorhelpers"
)

// Building a Talos VirtualMachineConfig document from the apps' short form, and checking it
// with the machinery's own validation against the node's whole config (a disk must name a
// declared pool, a name must be unique). See talos_vm_config.go for the exported calls.

const (
	vmFirmwareDefault = "uefi"
	vmPowerDefault    = vmPowerRunning
	// vmISOSuffix makes an image disk a cdrom: an installer ISO is attached read-only, without
	// a size or a format (upstream refuses both on a cdrom).
	vmISOSuffix = ".iso"
	vmMiB       = 1 << 20
	vmGiB       = 1 << 30
)

// vmBuiltinProfiles are the hardware profiles every Talos hypervisor knows ("" is host).
var vmBuiltinProfiles = []string{"host", "passthrough", "legacy"}

// vmForm is what the New and Edit sheets send. Its field names are decoded by hand by the
// apps: keep them stable.
type vmForm struct {
	Name          string            `json:"name"`
	CPUs          int64             `json:"cpus"`
	MemoryMiB     int64             `json:"memoryMiB"`
	Profile       string            `json:"profile"`
	PowerState    string            `json:"powerState"`
	Disks         []vmFormDisk      `json:"disks"`
	Interfaces    []vmFormInterface `json:"interfaces"`
	SerialConsole bool              `json:"serialConsole"`
}

type vmFormDisk struct {
	Name    string `json:"name"`
	Pool    string `json:"pool"`
	SizeGiB int64  `json:"sizeGiB"`
	Format  string `json:"format"` // "" (qcow2), qcow2 or raw
	Blank   bool   `json:"blank"`
	Image   string `json:"image"` // "library/file"; a .iso file is attached as a cdrom
}

type vmFormInterface struct {
	Name       string `json:"name"`
	Link       string `json:"link"`
	Attachment string `json:"attachment"` // "" (macvtap), macvtap or bridge
}

// vmHostTotals are the node's CPUs and memory; 0 when they could not be read.
type vmHostTotals struct {
	CPUs        int64
	MemoryBytes int64
}

func parseVMForm(formJSON string) (vmForm, error) {
	dec := json.NewDecoder(strings.NewReader(formJSON))
	dec.DisallowUnknownFields()

	var form vmForm
	if err := dec.Decode(&form); err != nil {
		return vmForm{}, fmt.Errorf("read the virtual machine form: %w", err)
	}

	form.Name = strings.TrimSpace(form.Name)

	return form, nil
}

// vmDocument finds the VirtualMachineConfig document named name in provider.
func vmDocument(provider talosconfig.Provider, name string) (*hypervisor.VirtualMachineConfigV1Alpha1, int) {
	for i, doc := range provider.Documents() {
		if vm, ok := doc.(*hypervisor.VirtualMachineConfigV1Alpha1); ok && vm.Name() == name {
			return vm, i
		}
	}

	return nil, -1
}

// buildVMDocument turns form into a VirtualMachineConfig. old is the document being edited
// (nil for a new VM): what the form does not show (firmware, cloud-init, CPU pinning, a disk's
// bus and boot order, an interface's MAC) is kept from it. The problems are the form values
// the document cannot hold.
func buildVMDocument(form vmForm, old *hypervisor.VirtualMachineConfigV1Alpha1) (*hypervisor.VirtualMachineConfigV1Alpha1, []string) {
	var problems []string

	doc := hypervisor.NewVirtualMachineConfigV1Alpha1()
	if old != nil {
		doc = old.DeepCopy()
	} else {
		doc.FirmwareConfig.FirmwareType, _ = hypervisorhelpers.VirtualMachineFirmwareTypeString(vmFirmwareDefault) //nolint:errcheck
	}

	doc.MetaName = form.Name

	doc.ProfileConfig = nil
	if p := strings.TrimSpace(form.Profile); p != "" {
		doc.ProfileConfig = &p
	}

	power := strings.TrimSpace(form.PowerState)
	if power == "" {
		power = vmPowerDefault
	}

	if state, err := hypervisorhelpers.PowerStateString(power); err != nil || state == hypervisorhelpers.PowerStateUnknown {
		problems = append(problems, fmt.Sprintf("power state %q: choose running or stopped", power))
	} else {
		doc.PowerStateConfig = state
	}

	switch {
	case form.CPUs <= 0:
		problems = append(problems, "give the virtual machine at least one CPU")
	default:
		doc.CPUConfig.CPUCount = uint32(min(form.CPUs, int64(^uint32(0)))) //nolint:gosec // capped
	}

	if form.MemoryMiB <= 0 {
		problems = append(problems, "give the virtual machine some memory")
	} else if doc.MemoryConfig.MemorySize.Value() != uint64(form.MemoryMiB)*vmMiB { //nolint:gosec // positive
		if size, err := byteSize(form.MemoryMiB, "MiB"); err == nil {
			doc.MemoryConfig.MemorySize = size
		}
	}

	doc.DisksConfig, problems = buildVMDisks(form.Disks, old, problems)
	doc.NetworkingConfig.InterfacesConfig, problems = buildVMInterfaces(form.Interfaces, old, problems)

	if form.SerialConsole || doc.ConsoleConfig.SerialConfig.SerialEnabled != nil {
		on := form.SerialConsole
		doc.ConsoleConfig.SerialConfig.SerialEnabled = &on
	}

	return doc, problems
}

func buildVMDisks(in []vmFormDisk, old *hypervisor.VirtualMachineConfigV1Alpha1, problems []string) (hypervisor.VirtualMachineDiskList, []string) {
	out := make(hypervisor.VirtualMachineDiskList, 0, len(in))

	for _, f := range in {
		name := strings.TrimSpace(f.Name)
		disk := hypervisor.VirtualMachineDisk{}

		if prev := oldVMDisk(old, name); prev != nil {
			disk = *prev // shallow: the pointers it shares are only read

			if f.SizeGiB > 0 && prev.DiskSize.Value() > uint64(f.SizeGiB)*vmGiB {
				problems = append(problems, fmt.Sprintf("disk %s: a disk cannot shrink (from %s to %d GiB): Talos ignores it",
					name, humanize.IBytes(prev.DiskSize.Value()), f.SizeGiB))
			}
		}

		disk.DiskName, disk.DiskPool = name, strings.TrimSpace(f.Pool)

		var problem string

		disk, problem = provisionVMDisk(disk, f)
		if problem != "" {
			problems = append(problems, "disk "+name+": "+problem)
		}

		out = append(out, disk)
	}

	return out, problems
}

// provisionVMDisk sets disk's type, size, format and source from the form's disk f.
func provisionVMDisk(disk hypervisor.VirtualMachineDisk, f vmFormDisk) (hypervisor.VirtualMachineDisk, string) {
	image := strings.TrimSpace(f.Image)
	if image != "" && f.Blank {
		return disk, "choose a blank disk or an image, not both"
	}

	prev := disk.ProvisionConfig.FromImageConfig
	disk.ProvisionConfig = hypervisor.VirtualMachineDiskProvision{}

	if image == "" {
		disk.ProvisionConfig.BlankConfig = &hypervisor.VirtualMachineDiskBlank{}
	} else {
		library, file, ok := strings.Cut(image, "/")
		if !ok || library == "" || file == "" {
			return disk, fmt.Sprintf("image %q: pick a file of a content library (library/file)", image)
		}

		from := &hypervisor.VirtualMachineDiskFromImage{ImageLibrary: library, ImageFile: file}
		if prev != nil && prev.ImageLibrary == library && prev.ImageFile == file {
			from.ImageDigest = prev.ImageDigest
		}

		disk.ProvisionConfig.FromImageConfig = from

		if strings.HasSuffix(strings.ToLower(file), vmISOSuffix) {
			disk.DiskType, _ = hypervisorhelpers.VirtualMachineDiskTypeString("cdrom") //nolint:errcheck
			disk.DiskSize, disk.DiskFormat = meta.ByteSize{}, hypervisorhelpers.VirtualMachineDiskFormatUnknown

			return disk, ""
		}
	}

	disk.DiskType = hypervisorhelpers.VirtualMachineDiskTypeUnknown

	if f.SizeGiB > 0 && disk.DiskSize.Value() != uint64(f.SizeGiB)*vmGiB {
		size, err := byteSize(f.SizeGiB, "GiB")
		if err != nil {
			return disk, err.Error()
		}

		disk.DiskSize = size
	}

	disk.DiskFormat = hypervisorhelpers.VirtualMachineDiskFormatUnknown

	if format := strings.TrimSpace(f.Format); format != "" {
		parsed, err := hypervisorhelpers.VirtualMachineDiskFormatString(format)
		if err != nil || parsed == hypervisorhelpers.VirtualMachineDiskFormatUnknown {
			return disk, fmt.Sprintf("format %q: choose qcow2 or raw", format)
		}

		disk.DiskFormat = parsed
	}

	return disk, ""
}

func buildVMInterfaces(in []vmFormInterface, old *hypervisor.VirtualMachineConfigV1Alpha1, problems []string) ([]hypervisor.VirtualMachineInterface, []string) {
	out := make([]hypervisor.VirtualMachineInterface, 0, len(in))

	for _, f := range in {
		iface := hypervisor.VirtualMachineInterface{}

		name := strings.TrimSpace(f.Name)
		if old != nil {
			for _, prev := range old.NetworkingConfig.InterfacesConfig {
				if prev.InterfaceName == name {
					iface = prev // shallow: the pointers it shares are only read
				}
			}
		}

		iface.InterfaceName, iface.InterfaceLink = name, strings.TrimSpace(f.Link)
		iface.AttachmentConfig = hypervisorhelpers.VirtualMachineInterfaceAttachmentMacvtap

		if a := strings.TrimSpace(f.Attachment); a != "" {
			parsed, err := hypervisorhelpers.VirtualMachineInterfaceAttachmentString(a)
			if err != nil {
				problems = append(problems, fmt.Sprintf("interface %s: attachment %q: choose bridge or macvtap", name, a))
			}

			iface.AttachmentConfig = parsed
		}

		out = append(out, iface)
	}

	return out, problems
}

func oldVMDisk(old *hypervisor.VirtualMachineConfigV1Alpha1, name string) *hypervisor.VirtualMachineDisk {
	if old == nil {
		return nil
	}

	for i := range old.DisksConfig {
		if old.DisksConfig[i].DiskName == name {
			return &old.DisksConfig[i]
		}
	}

	return nil
}

// byteSize is n units ("MiB", "GiB") as Talos writes a size by hand: "2048MiB".
func byteSize(n int64, unit string) (meta.ByteSize, error) {
	var size meta.ByteSize

	if err := size.UnmarshalText(fmt.Appendf(nil, "%d%s", n, unit)); err != nil {
		return meta.ByteSize{}, fmt.Errorf("size %d: %w", n, err)
	}

	return size, nil
}

// vmHostProblems are the refusals that need the node: no storage pool at all, an unknown
// profile, more CPUs or memory than the node has.
func vmHostProblems(form vmForm, provider talosconfig.Provider, totals vmHostTotals) []string {
	var problems []string

	if len(provider.StoragePoolConfigs()) == 0 {
		problems = append(problems, "this node declares no storage pool (StoragePoolConfig) for the virtual machine's disks")
	}

	if p := strings.TrimSpace(form.Profile); p != "" && !slices.Contains(vmProfiles(provider), p) {
		problems = append(problems, fmt.Sprintf("profile %q: the node knows no such hardware profile", p))
	}

	if totals.CPUs > 0 && form.CPUs > totals.CPUs {
		problems = append(problems, fmt.Sprintf("%d CPUs is more than the node has (%d)", form.CPUs, totals.CPUs))
	}

	if totals.MemoryBytes > 0 && form.MemoryMiB*vmMiB > totals.MemoryBytes {
		problems = append(problems, fmt.Sprintf("%d MiB of memory is more than the node has (%s)",
			form.MemoryMiB, humanize.IBytes(uint64(totals.MemoryBytes))))
	}

	return problems
}

// vmProfiles are the built-in hardware profiles and the node's own.
func vmProfiles(provider talosconfig.Provider) []string {
	out := slices.Clone(vmBuiltinProfiles)

	for _, p := range provider.VirtualMachineProfileConfigs() {
		out = append(out, p.Name())
	}

	return out
}

// withVMDocument is provider's documents with doc in place of the VM of the same name (or
// added at the end), or without the VM named remove when doc is nil.
func withVMDocument(provider talosconfig.Provider, doc *hypervisor.VirtualMachineConfigV1Alpha1, remove string) (*container.Container, error) {
	name := remove
	if doc != nil {
		name = doc.Name()
	}

	_, at := vmDocument(provider, name)
	docs := make([]cfgdoc.Document, 0, len(provider.Documents())+1)

	for i, d := range provider.Documents() {
		switch {
		case i != at:
			docs = append(docs, d)
		case doc != nil:
			docs = append(docs, doc)
		}
	}

	if at < 0 && doc != nil {
		docs = append(docs, doc)
	}

	return container.New(docs...)
}

// vmDocProblems is the machinery's validation of doc, and of the whole config c for what
// concerns doc (pools, CPU slices), in plain lines.
func vmDocProblems(doc *hypervisor.VirtualMachineConfigV1Alpha1, c *container.Container) []string {
	_, err := doc.Validate(joinRuntime{})
	problems := flattenErrors(err)

	_, err = c.ValidateAsClient(joinRuntime{})
	if err == nil {
		return problems
	}

	prefix := fmt.Sprintf("virtual machine %q: ", doc.Name())

	for line := range strings.SplitSeq(err.Error(), "\n") {
		line = strings.TrimSpace(strings.TrimPrefix(strings.TrimSpace(line), "* "))
		if _, rest, ok := strings.Cut(line, prefix); ok && !slices.Contains(problems, rest) {
			problems = append(problems, rest)
		}
	}

	return problems
}

// flattenErrors lists the leaves of errors.Join trees.
func flattenErrors(err error) []string {
	if err == nil {
		return nil
	}

	if joined, ok := err.(interface{ Unwrap() []error }); ok { //nolint:errorlint // walking the tree itself
		var out []string
		for _, e := range joined.Unwrap() {
			out = append(out, flattenErrors(e)...)
		}

		return out
	}

	return []string{err.Error()}
}

// encodeVMDocument is doc as YAML, its cloud-init data redacted.
func encodeVMDocument(doc *hypervisor.VirtualMachineConfigV1Alpha1) (string, error) {
	shown := doc.DeepCopy()
	shown.Redact(redacted)

	out, err := encoder.NewEncoder(shown, encoder.WithComments(encoder.CommentsDisabled)).Encode()
	if err != nil {
		return "", fmt.Errorf("encode the virtual machine: %w", err)
	}

	return string(bytes.TrimSpace(out)) + "\n", nil
}

// vmFormOf is doc as the form shows it, so the Edit sheet opens on the current values.
func vmFormOf(doc *hypervisor.VirtualMachineConfigV1Alpha1) vmForm {
	form := vmForm{
		Name: doc.Name(), CPUs: int64(doc.CPUConfig.CPUCount),
		MemoryMiB:  int64(doc.MemoryConfig.MemorySize.Value() / vmMiB), //nolint:gosec // a VM's memory
		Profile:    doc.Profile().ValueOrZero(),
		PowerState: doc.PowerStateConfig.String(),
		Disks:      []vmFormDisk{}, Interfaces: []vmFormInterface{},
		SerialConsole: doc.ConsoleConfig.SerialConfig.Enabled(),
	}

	for _, d := range doc.DisksConfig {
		disk := vmFormDisk{Name: d.DiskName, Pool: d.DiskPool, SizeGiB: int64(d.DiskSize.Value() / vmGiB), Blank: d.ProvisionConfig.BlankConfig != nil} //nolint:gosec // a disk size
		if d.DiskFormat != hypervisorhelpers.VirtualMachineDiskFormatUnknown {
			disk.Format = d.DiskFormat.String()
		}

		if from := d.ProvisionConfig.FromImageConfig; from != nil {
			disk.Image = from.ImageLibrary + "/" + from.ImageFile
		}

		form.Disks = append(form.Disks, disk)
	}

	for _, i := range doc.NetworkingConfig.InterfacesConfig {
		form.Interfaces = append(form.Interfaces, vmFormInterface{Name: i.InterfaceName, Link: i.InterfaceLink, Attachment: i.AttachmentConfig.String()})
	}

	return form
}

var errVMUnknown = errors.New("the node's machine config has no such virtual machine")
