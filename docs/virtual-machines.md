# Talos virtual machines

Part of the [Ichor documentation](../README.md#documentation).

Talos 1.15 can run virtual machines on a node itself, with the Talos Hypervisor system extension
(libvirt and QEMU/KVM): no Kubernetes and no KubeVirt. A VM is a `VirtualMachineConfig` document
of the node's machine config, and the node drives it through the Talos API. Ichor reads and
drives those VMs with the same client as `talosctl`. For KubeVirt and Harvester VMs, see
[Kubernetes → Virtual machines](kubernetes.md#virtual-machines).

**Pro in the Play build.** In the Google Play build, Talos virtual machines are part of
[Ichor Pro](https://cyrinux.github.io/ichor/pricing.html): the list, the sheet, power actions,
the console, the log, the screen image and the create, edit and remove sheets. Without Pro the
entries stay visible with a lock and open the Pro screen. The demo cluster shows the whole
feature free, and the open-source builds (GitHub, F-Droid) have it free on every cluster.

## Where they show

- **Node screen → Virtual machines:** on every node whose Talos has the hypervisor, with
  "1 running · 1 stopped · 1 failing" under it, or "No virtual machines." It opens that node's
  list, which is also where a new VM is created. A node older than 1.15, or without the
  extension, has no row.
- **Talos virtual machines (cluster-wide):** in the Storage group of the Kubernetes tools, when
  a node of the cluster runs VMs. The list shows the counts first, then one group per node: a
  node whose read failed says why, an older node says "Needs Talos v1.15 or newer", and a node
  without VMs is left out. This entry needs Kubernetes access; a reader-only talosconfig still
  gets the node rows.
- **Needs attention:** a VM that should run and is down, a VM in error and a failed disk come
  first in the list, each opening its sheet.

## A VM's sheet

- **What it reads:** the observed and the wanted power state, the stage, vCPUs and memory, the
  hardware profile, the addresses, the network interfaces (name, MAC, addresses), and each disk
  with its storage pool, size, phase, volume, format, read-only flag and error
  (`VirtualMachineStatus`, `VirtualMachineSpec`, `VirtualMachineDiskStatus`).
- **Start, Stop, Reboot** (like `talosctl hypervisor start|stop|reboot`): Stop and Reboot ask the
  guest. **Force stop** and **Force reboot** destroy the domain without asking it, after the
  VM's name is typed. A start or a stop lasts until the node reboots; then the VM's configured
  power state applies again, and the sheet says so. The list follows the VM for a few seconds
  after an action.
- **Serial console:** opens the guest's serial console in the app's terminal, like
  `talosctl hypervisor console`, on a running VM only. The node allows one session per VM:
  another one is refused while this one is open, and leaving the screen frees it. Only new output
  shows; what the guest wrote before is in its log.
- **Log:** the VM's serial log, like `talosctl logs --kind=vm`, with follow.
- **Screen:** on a running VM, **Show screen** reads one image of the guest's display (boot
  loader, login prompt or panic, even without a serial terminal), fitted to the sheet's width
  with the time it was taken; **Refresh** takes a new one. Nothing is read before the tap, and
  the image is kept in memory only, gone when the sheet closes.
- **Edit** and **Remove:** see below.

## Create, edit, remove

**New virtual machine** (one node's list) and **Edit** (a VM's sheet) open a short form: name,
CPUs and memory (with the node's totals), hardware profile, keep it running, serial console,
disks (a blank disk of a size on a storage pool, or a file of a content library; an ISO becomes
a CD-ROM) and network interfaces (a bridge, or macvtap on a physical link). A new form starts at
2 CPUs, 2 GiB and a 20 GiB blank root disk on the first pool.

**Review** sends the form to the Go core, which builds the `VirtualMachineConfig` document and
checks it, with the Talos machinery, against the node's whole config: an undeclared storage
pool, a disk that would shrink, a duplicate name, more CPUs or memory than the node has come back
as problems under their field, and nothing is shown. A valid form opens in the machine config
editor: the diff first, then the apply in try mode, with its countdown and an automatic revert
unless you tap Keep. A bridge attachment that cuts the node off is reverted like any other tried
change. Editing keeps what the form does not show (firmware, cloud-init, CPU pinning, disk bus
and boot order, interface MAC).

**Remove** asks for the VM's name typed and goes through the same review. Its disk volumes stay
on their storage pool: Talos never deletes them.

## Alerts

**Settings → Alerts → Talos virtual machines** (on by default, Talos clusters) reads every node's
VMs at each background check and notifies when a VM that should run is down, is in error, or has
a failed disk. A VM stopped on purpose, or still starting, never notifies. Tapping the
notification opens the list; the home-screen widget and the watch count a VM down as an issue.

## Roles

| What | Minimum role |
|---|---|
| The list, the sheet, the alerts | `os:reader` (VM specs come redacted below `os:admin`: only their cloud-init data is hidden) |
| Start, stop, reboot, forced stop or reboot | `os:operator` |
| Serial console and serial log | `os:admin` |
| The screen as an image | `os:admin` |
| Create, edit, remove (a machine config change) | `os:admin` |

Below the role a button needs, it is disabled with a note saying which role would allow it. See
[Roles](roles.md) for the Talos API calls and [Safety](safety.md) for the confirmations.

## What is not there

- **A live screen:** there is no VNC viewer, no keyboard or mouse input and no auto-refresh;
  the screen is one image at a time.
- **Storage pools and content libraries** have no screens of their own; the form lists them.
- **The demo cluster** shows three VMs on one node (one of them failing), a sample serial log and
  a sample screen, fills the form and shows the review; power actions, the console and the apply are refused, like
  every demo change.

In screenshot mode the VM names become `vm-1`, `vm-2`… and the addresses are masked like the
node's, and a VM's screen is always the sample image, never the guest's.
