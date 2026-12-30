# Kubernetes screens

Part of the [Ichor documentation](../README.md#documentation).

## Workload logs

**Logs of all pods** on a Deployment, StatefulSet or DaemonSet reads the logs of its pods through
the Kubernetes API (`get pods/log`), like `kubectl logs -l`, and merges them by time with a
coloured chip per pod. Type in the filter to keep the lines holding that text, whatever the case,
or turn on `.*` for a regular expression (Go syntax), pick a time range (15 min to 24 h, or all)
and the lines per pod, then copy or share the result as a file. The footer says how many lines
matched of those read, and "truncated" when a limit was reached: the first 20 pods, 2,000 lines
per pod, 4 MiB in all, keeping the newest. A pod that cannot answer (still starting, its node
down) shows no lines; a refused `pods/log` shows the refusal. Only what the kubelet still keeps
can be read. A pod's own log sheet has the same filter and time range.

**Top messages** (in the toolbar of both sheets) groups the loaded lines into their most repeated
messages: numbers, durations, ids (hex, UUIDs), IP addresses with their port, timestamps, quoted
strings and a pod name's generated suffix become `<*>`, so "connection to 10.0.0.7:5432 refused
after 30s" and its thousand twins are one row, with its count, its share of the log and, for a
workload, how many pods wrote it. Words and field names are kept. A tap filters the log on the
newest line of that message. It runs on the phone over the lines already loaded (the newest
4,000), with no call to the cluster, and needs at least 20 lines.

## Log search (Loki, VictoriaLogs)

The kubelet only keeps the current logs; a cluster running Loki or VictoriaLogs holds weeks of
them. **Kubernetes → Observe → Log search** finds the backend among the cluster's Services
(Loki's gateway first, then its read path, then a single binary; VictoriaLogs' `vlselect` or
single server) and reads it through the API server's service proxy, which takes `get` on
`services/proxy` in the backend's namespace. A backend outside the cluster is set by URL, with a
token or password kept in the phone's encrypted store, never in a backup; the tenant goes out as
`X-Scope-OrgID`.

Type a query in the backend's language (LogQL, LogsQL) or build one with the label picker, choose
1 h, 6 h, 24 h, 7 days or a custom range up to 31 days, and read the newest lines first, at most
500 per search. Queries can be saved per cluster, up to 20. A metric query is refused: it has no
log lines to show. A pod's log sheet and a workload's offer **Open in Loki** or **Open in
VictoriaLogs** on the same screen, with the pod's or workload's selector over 24 hours; the
selector uses the labels `namespace` and `pod`, so a shipper labelling them otherwise needs the
query edited by hand.

## Images report

The **Images report** button of the **Apps** screen opens a report of the images the inventory already
lists, with no other cluster read: the images run as `:latest` or with no tag (a digest pins
one), the repositories running several tags at once and on which nodes, the registries pulled
from with the Docker Hub count (anonymous pulls are rate limited; `nginx`, `docker.io/library/nginx`
and `index.docker.io/library/nginx` are one image), and on a Talos cluster the images a node
keeps that none of its containers runs (the pod sandbox image aside). A row opens the app's
sheet, or the node's Images screen. `just probe image-report [kube]` prints the same report.

## Image vulnerability scan

**Scan images** on an app's sheet (and on a Talos node's Images screen, and on the Summary of a
Pod, Deployment, StatefulSet or DaemonSet in the Kubernetes browser) looks for known
vulnerabilities in the images it runs, by digest, with Trivy or Grype (Settings → Kubernetes →
*Vulnerability scanner*, Grype by default) in a short-lived Job of the `ichor-imagescan`
namespace: the cluster downloads the vulnerability database and the image layers, not the phone.

- **Pinned scanners:** `aquasec/trivy` and `anchore/grype` (its `-debug` variant, which has a
  shell) are pinned by digest; the pod runs restricted, without a service account token, and only
  gets the pull credentials of the registries scanned.
- **Same report either way:** findings, filters and the SARIF, CycloneDX, HTML, CSV and JSON
  exports do not depend on the scanner. "New since the last scan" compares a scan with the last
  one by the same scanner, since the two name their findings differently.
- **Trivy Operator:** when it runs in the cluster, its reports are read instead, without a Job.
- **Kept reports:** completed scans stay on the phone, encrypted, for 90 days. The app's sheet
  says "Last scan 3 days ago · 2 new" and opens the report without scanning again; the report
  marks and filters what is new. **Activity → Scan reports** lists, opens and deletes them.

## CronJobs

**Kubernetes → CronJobs** lists every CronJob on a card: its icon and name, schedule (and time
zone), when it runs next or that it is suspended, the state of its latest run, a strip of its
recent runs (a hollow bar is a manual one) and how long the last one took. Running and failed
ones come first; tap a card for its recent runs.

**Run now** creates a Job from the CronJob's template after a confirmation, exactly like
`kubectl create job --from=cronjob/NAME`: named `NAME-manual-xxxxx`, annotated
`cronjob.kubernetes.io/instantiate: manual` and owned by the CronJob, so its history limits and
cleanup apply. A suspended CronJob can be run once without resuming its schedule; the
confirmation warns when a run is already in progress, since a manual run ignores the
`concurrencyPolicy`.

On iOS, swipe a workload, CronJob or node row for its first action and long-press it for the
rest: a workload swipes right to Restart and long-presses to Restart, Scale…, Share and Pin; a
CronJob swipes right to Run now and left to Suspend or Resume; a node swipes left to Cordon (or
Uncordon) and Drain…. Each opens the same confirmation as its button, and VoiceOver lists the
swipe actions in its actions rotor. On iOS a pod row works the same on the Pods tab, a node's
Kubernetes pods and a workload's pods (from the Workloads tab or the Apps screen): a tap opens
the pod sheet (its log; its ⋯ menu lists every action of the pod's catalogue), a long press
opens the pod actions menu (the whole catalogue, grouped), a swipe right opens the logs and a
swipe left asks to Delete. A refused action is listed dimmed, with the reason, in the menu and in
the sheet; VoiceOver gets Actions, Logs and Delete on the row.

On Android, a pod row works the same on the Pods tab, a node's Kubernetes pods and a workload's
pods (from the Workloads tab or the Apps screen): a tap opens the pod sheet (its log, with every
action of the pod's catalogue below), a long press or the More button opens the pod actions menu
(the whole catalogue, grouped), a swipe right opens the logs and a swipe left asks to Delete.
TalkBack gets Actions, Logs and Delete on the row. Swipe a workload or CronJob row for its first
action and long-press for the rest: a workload swipes right to Restart and long-presses to
Restart, Scale…, Pin and Share; a CronJob swipes right to Run now and left to Suspend or Resume. Each
opens the same confirmation as its button, an action the account may not take is dimmed with
the reason in the menu, and TalkBack lists every action on the row. A Kubernetes node swipes left
to Cordon (or Uncordon) and long-presses to Pods, Cordon, Drain…, Taints and labels… and, with the
setting on, the debug shell; a tap does what it did.

On a cluster without Talos, a tap on a node (the home screen or the nodes screen) opens its menu,
where **Pods** lists the pods scheduled on it in every namespace, live, with the phase filter and
the same pod actions as above. On a tablet or an iPad, where the nodes screen shows the picked
node beside the list, Pods is among that node's actions.
On a Talos cluster, a node's actions menu (Android: swipe left or long-press the node; iOS:
long-press it) lists them under **Kubernetes pods**, as its node screen does.

A pod named on another screen (an Argo CD or Flux app, the network map, the Apps sheet,
CloudNativePG and Garage instances, a volume's pods, the image scan report, a network policy's
pods and a dropped flow's peer, a Kubernetes event about a pod, a checkup finding about a pod —
crash loop, image pull, unschedulable, stuck starting, not ready, failed, OOM killed — the pods
of a rollout in progress, the dead pods of Clean up dead pods, the pods of a drain plan or run,
the pod chips of a workload's merged log, a log search hit's pod when its namespace label is
there, the pod header of a node's Containers tab when the role may reach the API server, and a
monitoring target that is down …) opens
its pod sheet right there, over the screen, without leaving it and without closing the sheet it
sits in; a long press opens the pod actions menu. A Flux app's pod row and an Apps sheet's pod
row keep the node one tap away on the row's trailing button; a pod box of the network map has
Open pod and Pod actions under the graph, and its Delete pod asks the same confirmation as a pod
row. In Clean up dead pods a tap still checks or unchecks the pod: a long press opens the pod
actions menu and the trailing button its sheet (its previous run and events tell why it died). A pin, a share link, a search result and an alert's
Open pod land on the Pods tab, scoped to the pod's namespace and searched for its name, with the
same sheet open. A pod that no longer exists opens the sheet anyway: it says so and shows the
pod's events. The object screen of a pod (resource browser, an owner link, a ConfigMap's or
Secret's "used by") has Pod actions in its bar (Android) or its menu (iOS), opening the pod
actions menu with the whole catalogue: Shell, Live flows and Previous run included. On Android
a bar saved with Logs or Port-forward shows Pod actions in their place.

**Pod actions.** The Go core keeps one catalogue of what can be done with a pod, in a fixed
order: Logs, Previous run (after a restart), Events, Explain with AI (an unhealthy or restarted
pod, with AI diagnosis on), Open in the logs backend, Live flows (with Hubble or Whisker), Shell,
Port-forward, YAML, Open workload, Open node, Pin, Share, Copy name, Add to home screen
(Android) and Delete. An action is listed when it applies to the pod on this cluster. Allowed,
or unknown because the permission could not be asked: enabled. Refused by the account's role:
still listed, disabled, with what was refused and the API server's reason; never hidden. Delete
is also disabled while the pod is terminating. A pod that is gone keeps Events, Open in the logs
backend, Pin, Share and Copy name. The permissions are asked once per namespace and kept a few
minutes (`just probe pod-actions NAMESPACE POD` prints a pod's list). On Android the pod sheet
and the pod actions menu render that list and nothing else: the same actions, in the same order,
from every list of pods, a refused one dimmed with the reason in both.

When kube-green has the namespace asleep, a workload sheet says so on the row (with its wake-up
time) and warns before scaling a workload or resuming a CronJob, since kube-green restores the
replicas it saved at the next wake-up and re-suspends the CronJob at the next sleep; a cluster
without kube-green shows nothing new.

## Rollout history, undo and pause

A workload's sheet lists its revisions, like `kubectl rollout history`, for Deployments (their
ReplicaSets) as well as StatefulSets and DaemonSets (their ControllerRevisions): each with its
images, age and change cause, the current one marked. Tapping an older revision opens what a
rollback to it would undo: the images from → to on top, then the pod template diff (the live
template against the revision's, masked like the YAML views in screenshot mode). **Roll back to
revision N** asks for the workload's name typed, then replaces the pod template like
`kubectl rollout undo --to-revision=N`, follows the rollout in the status sheet and records the
action in the log. A StatefulSet or DaemonSet with `updateStrategy: OnDelete` takes the template
but replaces no pod: the sheet says "pods update when deleted". The current revision has nothing
to undo.

A Deployment also has **Pause rollout** / **Resume rollout** next to Restart, like `kubectl
rollout pause|resume`: while paused, a change to its template waits, the rollout status says
"paused", and a restart or a rollback is refused until it resumes. The demo cluster lists sample
revisions with a diff and refuses both actions. RBAC: `list` on `replicasets.apps` or
`controllerrevisions.apps` for the history, `patch` on the kind for a rollback or a pause; a
kubeconfig without it shows the refusal before the tap.

**Kubernetes → Workloads → kube-green → a schedule → Edit schedule** moves it: the days, the sleep and
wake-up times ("HH:mm", cron syntax kept) and the time zone the times are in, written with them
so a time is never saved without its zone. "No wake-up" (sleep until changed by hand) is an
explicit switch, off by default. Values are checked on the phone before anything is sent; an
Argo CD app that self-heals the SleepInfo is named, since it would put the old schedule back.
kube-green has no "sleep now" or "wake up now": the schedule is the only thing changed.

Tune how a CronJob looks with these optional keys, as labels or annotations (an annotation wins;
the title and description hold spaces, so they must be annotations):

| Key | Value | Default |
|---|---|---|
| `ichor.levis.name/icon` | An icon name: one of the app's bundled logos (`postgresql`, `longhorn`, `velero`…) or any [Dashboard Icons](https://github.com/homarr-labs/dashboard-icons) slug, downloaded only when *Download missing app icons* is on in Settings | The app its image belongs to, as on the Apps screen, else a clock |
| `ichor.levis.name/title` | A display name, e.g. `Database backup` | The CronJob's name |
| `ichor.levis.name/description` | One line on what it does | None |
| `ichor.levis.name/trigger` | `"false"` hides **Run now** (a job that must only run on schedule); the Go core refuses it too | Manual runs allowed |

```yaml
apiVersion: batch/v1
kind: CronJob
metadata:
  name: db-backup
  labels:
    ichor.levis.name/icon: postgresql
  annotations:
    ichor.levis.name/title: Database backup
    ichor.levis.name/description: Dumps the shop database to S3
spec:
  schedule: "0 3 * * *"
  # …
```

Or on an existing CronJob:

```sh
kubectl -n shop label cronjob db-backup ichor.levis.name/icon=postgresql
kubectl -n shop annotate cronjob db-backup ichor.levis.name/title="Database backup"
kubectl -n shop label cronjob wipe-staging ichor.levis.name/trigger=false
```

An icon name that is not a lowercase slug (letters, digits, dashes) is ignored. The next run is
computed on the phone from the schedule and `timeZone` (UTC without one, like the controller on
Talos); the app shows none for a schedule it cannot read.

## Cluster checkup

**Kubernetes → Checkup** reads a dozen things nobody opens a screen for and sums them up: a
verdict, then one card per area with its findings, worst first, each worded with what to do and
Kubernetes' own message. The capacity card draws what the pods of each node request against
what it offers (the scheduler's view, not live usage); the volumes card the fill level of every
claim, read from each node's kubelet; the nodes card the roles, taints and labels; the Helm card
the releases at their latest revision, each one opening its history, values, notes and manifest,
where a failed upgrade can be rolled back.

On a large cluster the first read takes a while: the screen shows what it is reading meanwhile,
step by step (pods, nodes, claims, then each card), with a bar that fills as they finish and the
kubelets asked so far for the volumes. `just probe checkup` prints the same steps to stderr.

- **Thresholds:** a volume warns at 85 % and is critical at 95 % (inodes 90 / 98 %), a node at
  90 % of its allocatable CPU or memory requested, a quota at 90 %. A pod counts as stuck after
  5 minutes Pending or 10 minutes starting; a deletion after 10 minutes; a certificate request
  after 10 minutes without an answer; a Helm `pending-*` after 10 minutes.
- **Deprecated APIs** come from the API server's own `apiserver_requested_deprecated_apis`
  metric: what was requested since it started, not by whom (the audit analysis on the API server
  screen names the client). Critical when the next minor release removes the version.
- **Webhooks:** a `failurePolicy: Fail` webhook whose Service has no ready endpoint refuses every
  request it matches, cluster-wide; `Ignore` silently skips it. Webhooks called by URL are not
  checked.
- **Network test leftovers:** an `ichor-netperf-*` namespace Ichor created and could not delete
  (the app was closed mid-test) shows under stuck deletions after 30 minutes, with a Delete
  button; only such a namespace can be deleted from there.
- **Room to drain:** a rough sum of requests over the schedulable nodes, without affinities: a
  note, never an alert.
- **Crossplane:** a managed resource or composite whose `Synced` condition failed and a package
  (Provider, Configuration, Function) not installed or not healthy are critical; a resource not
  ready after 15 minutes and a definition not established are warnings. A paused resource is
  not a finding. Since it runs at every background check, it reads at most 2,000 managed
  resources of each kind (the Crossplane screen reads them all): past that, a problem further
  down the list is not seen. Condition messages are cut to 300 characters.
- **Web address certificates:** the certificate each host of an Ingress tls entry (or the rule
  hosts behind its wildcard), a Gateway HTTPS listener that names a host, or a Traefik
  IngressRoute serves, read from a TLS handshake (port 443, a Gateway listener's own port;
  what a browser sees, dialled straight from the phone; never from the Secret, so no private
  key reaches the phone). Expired is
  critical; expiring within 14 days or not naming the host (a Secret the proxy cannot find
  serves its default certificate) are warnings. A certificate cert-manager writes is left to
  its own alerts. Up to 40 hosts per check, each read at most every 30 minutes; a host the
  phone cannot reach says nothing. The app sheet's and the Services screen's web addresses
  show the same badge.
- **Tailscale:** with the Tailscale operator installed, an operator Deployment with replicas not
  ready, a Connector whose `ConnectorReady` failed (named with its role: subnet router, exit
  node, app connector) and a ProxyGroup with no proxy available are critical. An operator scaled
  to zero, a Connector the operator has not reconciled yet, a Connector or ProxyGroup naming a
  ProxyClass that does not exist, a ProxyGroup with some proxies down and a ProxyClass that is
  not ready while something uses it are warnings. One still reconciling a changed spec is not a
  finding. "Open Tailscale" leads to the screen.
- **Cluster lifecycle:** on a management cluster running Cluster API or Sidero Metal, a workload
  cluster that failed, a Machine that failed and a Sidero server in use but powered off are
  critical; a cluster still provisioning after an hour, a Machine stuck in a provisioning phase
  (or in Deleting) for over 30 minutes, a MachineDeployment short of available workers (not
  while it scales) and a server waiting to be accepted (five named, then a count) are warnings.
  Each fix line names the `clusterctl` or `kubectl` command; "Open Cluster lifecycle" leads to
  the screen.
- **Plugins:** the findings of every plugin the cluster runs, under the plugin's name and worded
  by the plugin; tapping one opens the plugin's screen. A plugin the account may not read is
  named in the card's error; External Secrets stays in the secrets card. See
  [docs/plugins.md](plugins.md#findings).
- **Alerts:** Settings → Alerts → Cluster checkup runs it at every background check (it lists every
  pod and asks each kubelet). A critical finding notifies at once, a warning when seen on two
  checks in a row, a cleared one once; a section that could not be read keeps what it knew.
- **Hardware sensors:** a node's *About this node* screen shows its temperatures (with each
  sensor's max and critical limits), fans, per-core CPU frequency with the governor, the CPU's
  thermal throttle counters and its PCI devices, read with `os:reader` from `/sys/class/hwmon`,
  the thermal zones and `CPUFreqStats` (Talos 1.5+). Cores held below 70 % of their top speed
  under the `performance` governor, or a sensor above its max, mark the node *Throttled* there
  and, once that screen was opened, on its row in the node lists. A VM has no Sensors card.
- **CPU scaling and NUMA (Talos 1.15):** *About this node* lists the node's cpufreq policies
  (governor, the CPUs each drives, the frequency window, the energy preference, the core type on
  hybrid CPUs and the `CPUScalingConfig` document that set it) and, on a machine split in
  several NUMA nodes, each node's CPUs and memory, read from the `CPUScalingStatus` and
  `NUMATopology` resources. A `powersave` policy on a throttled node adds a hint: that governor
  is a classic cause of a slow node. An older Talos, a VM without a cpufreq driver and Talos in
  a container show neither card.
- **Spare parts:** *Find spare parts* next to the system, each memory module and each disk on
  *About this node* opens a page of the Ichor site, in your browser, with the part's
  manufacturer, model or part number and serial number: copy them, open the vendor's support
  or warranty page, or search the web. The app itself contacts no vendor; the details travel
  after the `#` of the address, which browsers keep to themselves.
- **Temperature alert:** Settings → Alerts → Node temperatures (off by default, Talos clusters)
  reads every node's hottest sensor at each background check.
  - **Running hot:** a node at its sensor's critical limit − 5 °C (else its max) notifies at once.
    You can set one temperature for every node instead (60–100 °C).
  - **Back to normal:** said once the node is 3 °C under the limit, so a sensor hovering at the
    limit does not flap.
  - **Throttled:** notifies when seen on two checks in a row.
  - **Tapping it:** opens the node's Hardware screen.
- **Disk partitions:** a node's *Storage* screen opens on its disks: per disk a bar of its
  partitions (EFI, META, STATE, EPHEMERAL, user volumes) and the unallocated space, then one row
  per partition with its filesystem, whether it is encrypted, its UUID and size, read with
  `os:reader` from the `block.talos.dev` resources (Talos 1.8+).
- **Rollback:** on a node's upgrade screen, the menu offers `talosctl rollback` (os:admin): the node
  reboots at once into the Talos it ran before its last upgrade, for an upgrade that boots but
  misbehaves. Talos rolls back by itself one that does not boot.
- **Extensions before an upgrade:** once the target version is chosen, the upgrade screen
  checks the node's system extensions against the Image Factory's official list for that
  version. Any extension with no build is named, since the node would come back without it.
  An image from another registry, or a factory that cannot be reached, is said to be
  unchecked.
- **Between Talos and HeimdallOS:** an upgrade from one to the other asks you to acknowledge
  that the node changes operating system, on its own upgrade screen and in the cluster plan.
  The release installer is swapped for the other system's, and an Image Factory image with a
  HeimdallOS version is flagged before anything starts: the factory does not build HeimdallOS.
- **Drain before an upgrade:** a Talos version that upgrades without draining the node first
  (1.18 and later, through the LifecycleService) gets a "Drain the node first" switch on the
  upgrade screen, on by default. The upgrade then runs as a node maintenance: cordon, drain
  (PodDisruptionBudgets honoured), upgrade, wait until the node is back and Ready, uncordon. A
  drain that cannot finish stops before the upgrade is requested and leaves the node cordoned.
- **Pre-pull the image first:** the upgrade screen's "Pre-pull the image on all nodes" downloads
  the installer on every node ahead of the maintenance window (`talosctl image pull`, os:admin),
  three nodes at a time, so each reboot does not wait for the download. A node's Images screen
  can pull any image on every node the same way, into the Kubernetes or the system images. A
  node that cannot pull shows its error; the others go on.
- **Cluster upgrade (cluster menu → Upgrade cluster…, or "Upgrade all" in the rollout):** every
  node to one Talos version, one after the other (os:admin).
  - **Order:** control planes first, the etcd leader last of them (it hands its leadership over
    first), then the workers. Each node keeps its own installer registry and schematic.
  - **Gates:** between nodes, the node must run the new version and be Ready, and etcd must be
    healthy without alarms. Then the cluster settles for a minute. A failed gate pauses the roll
    with its reason, and Resume checks again.
  - **Drain:** "Drain each node first" (on by default) cordons and drains each node before its
    upgrade, for Talos versions whose upgrade does not drain by itself.
  - **Pause and Abort:** both take effect before the next node; a node being upgraded is never
    interrupted. After an abort, the nodes upgraded stay upgraded.
  - **Continue:** a lock on the cluster (a Lease in `kube-system`, renewed while the roll runs)
    keeps two phones from rolling at once. If the app stops mid-roll, the lock expires within
    minutes, and the plan screen offers **Continue**, starting with the nodes left.
  - **In the background:** Android keeps the roll going in a notification ("Upgrading 3/7:
    worker-2, Rebooting") with a progress bar, Pause / Resume and Abort. iOS stops it once
    suspended, so keep Ichor open until the end.
- **Kubernetes upgrade (cluster menu → Upgrade Kubernetes…), like `talosctl upgrade-k8s` (os:admin):**
  - **Versions offered:** the latest patch of the minor the cluster runs and of the next one,
    within what every node's Talos supports. Another version can be typed, inside the same limits.
  - **The plan:** each control plane's API server, controller manager, scheduler and kube-proxy
    images, then each node's kubelet, current version → new. Also the deprecated APIs still in
    use (critical when the target removes them), and the blockers.
  - **Dry run first (on by default):** each node checks its change without applying it; the
    upgrade is then one tap away. Only the image fields change, and a change that would need a
    reboot is refused.
  - **The run:** one control plane at a time, waiting for its static pods to run the new version
    and be Ready, then each kubelet, then the kube-proxy DaemonSet.
  - **Cancel:** stops after the node being changed. The nodes done keep the new version, and
    starting again continues with the others.
  - **Going back:** there is no undo; returning to the previous version is another upgrade.
- **Adding a node from the phone (overview menu → Add a node…, os:admin):** boot the new machine
  from the Talos ISO and type the address its console shows. "Add a node…" is the one entry for
  growing a Talos cluster; on an Omni cluster it asks the same question, and Omni adds the
  machine once it boots with the join arguments. It starts with **Where is the new machine?**: a
  server at a cloud provider, then which one, or a machine of your own.
  - **Booting it (Add a node… → A machine of your own):** the phone cannot serve a network boot
    itself (DHCP and TFTP need privileged ports), so it shows what does, for the cluster's Talos
    version and Image Factory schematic: the `siderolabs/booter` command (docker or podman) for a
    Linux laptop of the machine's network, the ISO, the iPXE URL, and the kernel, initramfs and
    command line for a PXE server of your own. Each has Copy, Share and a QR code. On an Omni
    cluster it adds the join kernel arguments, which carry the join token (hidden in privacy
    mode).
  - **On a cloud host (Add a node… → A server at a cloud provider → yours):** Hetzner Cloud, OpenStack
    (OVHcloud Public Cloud) and Scaleway create a server from an image plus a user data text, and
    Talos reads that text as its machine config at first boot. Create the server from the Talos
    cloud image the card lists for your Talos version and schematic (`hcloud`, `openstack`,
    `scaleway`), and paste the user data the app gives you: on an Omni cluster it is Omni's join
    config, and the machine appears among Omni's machines, not yet allocated; on a plain Talos
    cluster it is the full config of a new member (role, host name and install disk asked, made
    from a member as below), and the node joins on its own. That text carries the cluster's
    secrets: the first Copy or Share asks to confirm, privacy mode refuses it, and each one is
    recorded in the activity log. It is too long for a QR code. Most clouds accept up to 32 KiB of
    user data (Hetzner's limit); a larger config shows a warning. Scaleway needs the Talos guide's
    disk layout, and some of its instance types need `apply-config` instead. Scaleway Elastic Metal
    and Dedibox cannot install a custom image without KVM or rescue mode, so they are not
    supported.
  - **At Hetzner Cloud, from the phone (Add a node… → A server at a cloud provider → Hetzner):** add a
    project's Read & Write API token (Test tells a read-only one apart, which cannot be saved), then
    pick a server type, a location and a Talos snapshot the project holds; the price before tax
    shows before you type the host name to confirm. The app creates the server with the user data,
    follows it until it runs, then follows the node until it joins, or until the machine appears in
    Omni (allocate it there). A failed or stopped run deletes the server it created, except a
    control plane that already answered: it may be an etcd member, so remove the member first, then
    delete the server. Each run is in the activity log. A project with no Talos snapshot gets one
    from the app itself (**Make a Talos snapshot**): a throwaway server in Hetzner's rescue system
    for a few minutes, billed by Hetzner and deleted after, writes the Image Factory's image for
    your Talos version and schematic, the way
    [`hcloud-upload-image`](https://github.com/apricote/hcloud-upload-image) does from a computer;
    see [safety](safety.md). The token can delete everything in its project and never expires: it
    stays sealed on the device and is not in backups.
  - **At OVHcloud Public Cloud, from the phone (Add a node… → A server at a cloud provider →
    OVHcloud):** add an IAM service account (client id and secret; the app prints the IAM policy to
    give it, only the calls it makes on one project, and Test says whether it may create), then pick
    a region, a flavor and a Talos image the project holds; the hourly price before tax shows when
    the public catalog answers. The app creates the instance with the user data, follows it until it
    is active, then follows the node until it joins, or until the machine appears in Omni. A failed
    or stopped run deletes the instance it created, with the same control-plane exception as Hetzner;
    a create that gets no clear answer deletes nothing and says to check the project, because
    instances carry no label to find them by. The Talos image is made from the phone: **Make a
    Talos image** on the card (first when the region lists no Talos image) shows the helper's
    flavor and hourly price before tax, then runs the way the Hetzner snapshot is made, with its
    steps, Stop and the run's own message on a failure (the probe's `ovh image TEMPLATE REGION -yes`
    is the same run without the app): a throwaway
    Debian instance of the cheapest flavor, billed by OVHcloud for a few minutes, is put in rescue
    mode, the rescue system writes the Image Factory's image for your Talos version and schematic
    to the instance's own disk (it refuses when it cannot tell which disk that is), and the stopped
    instance becomes a snapshot named `talos-<version>-<schematic>` in that region, listed first
    on the create card and picked there when the run ends; the instance is deleted on every path.
    The snapshot's storage is then billed per GB-month. The run needs five more actions in the IAM
    policy the app prints (rescue mode, stop, snapshot, read and delete snapshots); an account with
    the older policy still lists its images, and the sheet and a failed run offer **Copy the IAM
    policy** again. An image can still be uploaded once from a computer: download the Image
    Factory's `openstack-<arch>.raw.xz`, unpack it, then
    `openstack image create --disk-format raw --file openstack-amd64.raw talos`. The secret stays
    sealed on the device and is not in backups. Other OpenStack hosts use **Another provider** and
    paste the user data. Elsewhere the app calls no provider API.
  - **At Scaleway, from the phone (Add a node… → A server at a cloud provider → Scaleway):** add an
    API key (access key, secret key and, optionally, the project id; the app prints the IAM policy to
    attach to the key's application, the Instances and Block Storage permission sets on one project,
    and Test says whether it may create), then pick a zone, a Talos image the project holds (Talos
    images first), a type of that image's architecture (the ones without local storage get their
    data volume on Block Storage) and a security group (`ichor-nodes` once the app made it, else the
    project's default, is picked); the hourly
    price before tax shows before you type the host name to confirm. The app creates the Instance
    with the user data and a data volume for EPHEMERAL, follows it until it runs, then follows the
    node until it joins, or until the machine appears in Omni. A failed or stopped run deletes the
    Instance, its volumes and its flexible IP, with the same control-plane exception as Hetzner; see
    [safety](safety.md). A zone with no Talos image of the cluster's architecture gets one from the
    app itself (**Make a Talos image**, also offered as "Make another Talos image"): the sheet shows
    the helper's type, its hourly price before tax and the minutes it runs, and says the 10 GB
    snapshot behind the image is then billed by Scaleway per GB-month. A throwaway Ubuntu Instance
    with an empty Block Storage volume writes the Image Factory's image for your Talos version and
    schematic to it; the app snapshots the volume, makes the image from the snapshot, deletes the
    Instance, its volumes and its IP, and picks the new image on the card. Stop deletes the same,
    and an unfinished snapshot or image. Uploading the image from a computer, as the Talos guide for
    Scaleway shows, still works. The project's default security group lets everything in, so above the picker
    **Make a security group for the nodes** makes one group `ichor-nodes` in the zone (tagged
    `ichor-managed`, stateful, inbound dropped unless a rule lets it in) or reuses it, and lets in
    only every protocol from each cluster member's public IPv4 and, on plain Talos, TCP 50000 from
    this phone's address of the day; the card lists the rules (and says which member has no public
    address) before you create, then picks the group. With any other group on a plain Talos cluster,
    that group must let the phone reach TCP 50000 (and 6443 on a control plane). The secret key
    stays sealed on the device and is not in backups.
    Scaleway Elastic Metal and Dedibox are not supported.
  - **At AWS EC2, from the phone (Add a node… → A server at a cloud provider → AWS):** add access
    keys (and a session token, from `aws sts get-session-token` or the SSO portal, if they are
    temporary) and their region; the app prints the IAM policy to give their user, only the calls
    it makes, and Test says whether they may run instances (a `RunInstances` dry run, which creates
    nothing). Or sign in with **IAM Identity Center** instead, as `aws sso login` does: the start
    URL and its region, the code to approve in the browser, then the account and role from a list;
    the role's permission set must allow the actions of the printed policy. No long-lived key is
    made: the role's temporary keys (a 1 to 12 hour session) are fetched again with the Identity
    Center token, renewed while that session lives (8 hours by default, set by your
    administrator), and the card asks you to sign in again after it ends. The refresh token and
    the role's keys are sealed on the device like access keys, never in backups or logs. Then pick
    an instance type (grouped by architecture), the Talos AMI, a subnet and its
    security groups, and whether the instance gets a public address (the subnet's setting by
    default). The official Talos AMI of the cluster's version and of the type's architecture is
    listed for the region; AMIs of your own are listed by name when the account has them. The
    official AMI boots Talos without the cluster's extensions, so **Make a Talos AMI** makes one of
    the cluster's own image: a throwaway Amazon Linux instance runs for about ten minutes, writes
    the Image Factory's image for your Talos version and schematic to an extra volume and powers
    off; the app snapshots the volume, registers the AMI (tagged with the version and schematic)
    and terminates the instance, and the new AMI is picked for the node. The cost line comes first
    (the instance's hourly price, then the snapshot's price per GB-month); the instance is billed
    by AWS, and the snapshot stays, billed per GB-month, until you delete it at AWS. Stop
    terminates the instance and deletes an unfinished snapshot or AMI; see [safety](safety.md).
    The instance's subnet must reach the internet (one that assigns a public IP). **Use a network
    Ichor sets up** picks one for you in the region's default VPC: its first subnet that assigns a
    public IP, and a security group `ichor-nodes` that the app makes once (tagged `ichor-managed`)
    and reuses, allowing all traffic from the group itself (the nodes reach each other) and, for a
    plain Talos cluster, TCP 50000 from the phone's public address of the day only (learned from
    `checkip.amazonaws.com`; each rule names the address and the date). Nothing is opened to the
    world, 6443 is never opened, and the group is kept: the app never deletes it. An account
    without a default VPC is refused with the step to take at AWS (VPC → Actions → Create default
    VPC); no VPC, subnet or gateway is made. **Pick mine** lists the existing subnets and security
    groups instead: a group that allows traffic from itself is enough for Omni, while a plain Talos
    node must be reachable from the phone on port 50000 of the address the app follows, and a
    picked group open to the world on every port is flagged. The user data
    must fit EC2's 16 KB. The hourly price in USD before tax comes from the AWS Price List, or
    says "price unavailable". The app creates the instance with the user data, follows it until it
    runs, then follows the node until it joins, or until the machine appears in Omni. A failed or
    stopped run terminates the instance it created, with the same control-plane exception as
    Hetzner; a create that gets no clear answer is looked up by its client token and terminated.
    The keys stay sealed on the device, under their account id, and are not in backups.
  - **At Azure, from the phone (Add a node… → A server at a cloud provider → Azure):** add a
    service principal (the tenant, client id and client secret `az ad sp create-for-rbac` prints,
    the subscription id, the cloud, and the resource group it may work in); the app prints the
    custom role to create (`az role definition create`) and assign to it on that resource group
    (`az role assignment create --role "Ichor node creator" --scope /subscriptions/…/resourceGroups/…`),
    only the calls it makes, and Test reads the principal's permissions there (Azure has no dry
    run; nothing is created). Or sign in with a **Microsoft account** instead, as
    `az login --use-device-code` does: the code to enter in any browser, then the subscription from
    a list. It uses Azure CLI's public client and any work or school account unless you enter a
    tenant (a personal Microsoft account needs the tenant of its subscription) or the client id of
    your own app registration that allows public client flows (when a tenant blocks Azure CLI's).
    Assign the printed role to the account, or to one of its groups, on the resource group. The
    refresh token is sealed on the device like a secret, never in backups or logs, and renewed as
    the app uses it; after 90 days without use (the default, set by your administrator) the card
    asks you to sign in again. Then pick the resource group (its location is listed; another
    location can be picked), the Talos image the subscription holds (a managed image or a gallery
    image version, tagged with the cluster's Talos version first), a VM size that boots the
    image's architecture and Hyper-V generation, a virtual network and subnet, an optional network
    security group, whether the VM gets a public address (on by default unless the subnet has a NAT
    gateway) and the OS disk size (20 GB by default). **Make a network for the node** (offered
    first when the location has none) makes, or reuses, the security group and the virtual network
    `ichor-nodes` in the resource group, then picks them with a public address for the VM: nothing
    is opened to the world, Azure's default rules let the network reach itself, and on plain Talos
    one rule more opens port 50000 to this phone's public address only (Omni needs outbound access
    only). A plain-Talos cluster elsewhere may need peering to reach the node. Or pick an existing
    network and group: one that allows the virtual network is enough for Omni, while a plain Talos
    node must be reachable from the phone on port 50000 of the address the app follows, and a group
    that lets the Internet reach that port is flagged with the rule that does. The custom data must fit Azure's 64 KB once encoded.
    The hourly price in USD before tax comes from Azure's Retail Prices API (public cloud only), or
    says "price unavailable". The app creates the public address, the network interface and the
    VM, follows it until it runs, then follows the node until it joins, or until the machine
    appears in Omni. A failed or stopped run deletes the VM with its disk, network interface and
    address, with the same control-plane exception as Hetzner; a create that gets no clear answer
    is looked up by name and its run tag. The principal stays sealed on the device, under its
    subscription id, and is not in backups. Azure has no official Talos image, so **Make a Talos
    image** makes one of the cluster's own image, with no laptop and no storage account: a
    throwaway Ubuntu VM runs for about ten minutes in the picked resource group and location, with
    a public IP to reach the Image Factory, and writes the Factory's VHD for your Talos version and
    schematic to an empty data disk through Run Command; the app makes a managed image from that
    disk (tagged with the version, the architecture and the schematic), then deletes the VM, its
    disk, network interface and IP, and the data disk, and the new image is picked for the node.
    The cost line comes first (the helper's hourly price, then the image's storage, billed as a
    managed disk per GB-month until you delete it at Azure). Stop deletes the helper, its data
    disk and an unfinished image; see [safety](safety.md).
  - **At Google Cloud, from the phone (Add a node… → A server at a cloud provider → Google
    Cloud):** paste a service account key (the JSON file `gcloud iam service-accounts keys
    create` writes) or pick the file; the sheet shows only the key's email and project, never the
    key. The app prints a custom role with only the calls it makes: create it with
    `gcloud iam roles create ichorNodeCreator --project PROJECT_ID --file role.yaml` and grant it
    with `gcloud projects add-iam-policy-binding PROJECT_ID --member
    serviceAccount:SERVICE_ACCOUNT_EMAIL --role projects/PROJECT_ID/roles/ichorNodeCreator`.
    Or **sign in with your Google account** instead, with the sign-ins GKE uses: gcloud's own
    client in the browser, an OAuth client of your own, a workforce login config, or
    **Sign in with Google** (Play build and iOS), listed first where the build offers it. On
    Android that sign-in gives the app an access token of about an hour, which it renews
    silently (on Test, on the options, and before a create or an image run); if Google asks for
    the account again, the card says to sign in again. Then pick the project the calls are billed to (the quota project):
    grant the printed role to your account (`--member user:YOUR_EMAIL`), and the account needs
    `serviceusage.services.use` on that project (Service Usage Consumer), else Test names the
    project it may not use. A session from gcloud's client ends after 7 days while Google keeps
    its consent screen in Testing; the card then says to sign in again.
    Enable the Compute Engine API in the project; Test also needs Cloud Resource Manager to check
    the role (`testIamPermissions`), and the price needs Cloud Billing. Test says whether the key
    may create VMs, or names the permissions it lacks, or links to the page that enables a missing
    API. Then pick the project, the zone, a machine type (grouped by architecture), the Talos image
    the project holds, a network and its subnet in the zone's region, whether the VM gets a public
    address (on by default) and the boot disk size (20 GB by default). An image labelled
    `ichor-talos-version` with the cluster's version is listed first; an image registered by hand
    as the Talos guide for GCP says is listed too. An Arm machine type boots only a
    `UEFI_COMPATIBLE` image. **Use a network Ichor sets up** (above the network picker) picks the
    project's `default` network and its subnet in the zone's region, and adds two VPC firewall
    rules once, both aimed at the `ichor-node` network tag every node the app makes carries:
    `ichor-nodes-internal` (all traffic from tagged nodes to tagged nodes) and, for a plain Talos
    cluster, `ichor-phone-50000` (TCP 50000 from the phone's public address of the day only,
    learned from `checkip.amazonaws.com`; the description carries the date, and a later run from
    another address adds it to the same rule). Nothing is opened to the world, 6443 is never
    opened, and the rules are kept and reused: the app never deletes them. The rules row lists
    the VPC firewall rules aimed at the tag; a hierarchical or network firewall policy of your
    organisation may still deny what they allow. The service account needs the firewall
    permissions of the printed role (`compute.networks.updatePolicy` is what lets it add rules to
    the project's networks), checked before any write. A project without the `default` network
    (the `compute.skipDefaultNetworkCreation` organisation policy) is refused with the steps to
    take at Google Cloud (VPC network → Create VPC network → automatic subnets); no network or
    subnet is made. **Pick mine** lists the existing networks and subnets instead: the `default`
    network's `default-allow-internal` rule is enough for Omni, while a plain Talos node must be
    reachable from the phone on port 50000 of the address the app follows, and a network with a
    firewall rule that opens port 50000 (or everything) to the world is flagged; without a public
    address, a network with no Cloud NAT in the region is flagged, since the node then has no
    route out. The VM is named after the host name, so the
    host name follows Compute Engine's rule (lowercase letters, digits and hyphens). The user data
    must fit Compute Engine's 256 KiB metadata value. The hourly price in USD before tax comes from
    the Cloud Billing Catalog, or says "price unavailable". The app creates the VM with the user
    data, follows it until it runs, then follows the node until it joins, or until the machine
    appears in Omni. A failed or stopped run deletes the VM it created with its boot disk, with the
    same control-plane exception as Hetzner; an insert that gets no clear answer is looked up by
    name and kept only when its run label is the run's. The key stays sealed on the device, under
    its project id, and is not in backups. **Make a Talos image** (under the machine type, once a
    subnet is picked) makes one of the cluster's own image, with no laptop and no bucket: a
    throwaway Debian VM (`e2-small`, or `t2a-standard-1` for Arm) runs for about ten minutes in the
    picked zone and subnet, with a public address when the card's switch is on (else the subnet
    needs Cloud NAT), and writes the
    Image Factory's GCP disk for your Talos version and schematic to an empty 12 GB data disk; the
    app makes an image from that disk (family `talos-<arch>`, labelled with the version, the
    architecture and the schematic), then deletes the VM, its boot disk and the data disk, and the
    new image is kept in the project and picked for the node. The cost line comes first (the
    helper's hourly price, then the image's storage per GB-month until you delete it at Google
    Cloud). It needs the image permissions of the printed role: a role created before this step
    is brought up to date with `gcloud iam roles update ichorNodeCreator --project PROJECT_ID
    --file role.yaml`. Stop deletes the helper, its data disk and an unfinished image; a
    delete Google has not finished is reported as still billed, with the resource and the zone;
    see [safety](safety.md).
  - **Maintenance mode:** the node is read over the maintenance API (disks, links, version), which
    has no authentication: the phone must be on the same LAN or on a VPN that reaches it, and a
    public address is refused.
  - **Its config:** made in memory from a member of the same role (its secrets, CAs and tokens),
    with the new host name, install disk and, optionally, a static address. Only a redacted
    preview is shown, and nothing secret is stored on the phone.
  - **What is sent, and how:** after the host name is typed (and the app lock passed), the full
    config goes once, over TLS without client authentication, to the address you typed, as
    `talosctl apply-config --insecure` does. It is never retried, nor sent to another address.
  - **Following it:** send → install → reboot → booted → joining (Talos ready, the Kubernetes node
    Ready) → added to the context's nodes. A control plane also waits for its etcd member to be
    healthy, and etcd counts one more member. After 15 minutes the run stops and says what to
    check (console, disk, network). Stopping only stops following: the install cannot be undone.
  - **Host names:** a host name a cluster member already has is refused, since the run could end
    up following that member. To replace a dead node that cluster discovery still lists, turn on
    "Replaces a node with this host name": the old member's addresses are then never followed.
- **Long runs in the background (Android):** an upgrade, a cluster or Kubernetes upgrade, a
  maintenance, a node join, a config try or apply, an image pull or scan goes on after you leave
  the app, each in its own notification of the one **Operations** channel. It shows the step and,
  where the run counts (nodes, images), a progress bar. Its buttons act from the shade: **Stop**,
  **Pause** / **Resume** and **Abort** for a cluster upgrade, **Stop following** for what cannot be
  stopped, **Keep** / **Revert now** for a try. With the app lock on, Stop, Abort and Keep open the
  run's screen instead. Tapping the notification opens the run's screen.
- **Live Updates (Android 16 and later):** the same notification is a Live Update: a chip in the
  status bar with the count ("2/5", or a config try's countdown), the run at the top of the shade
  and of the lock screen, and a bar with one segment per step (the nodes of a cluster upgrade),
  with the same buttons. With the app lock on, the lock screen still names no node. With Live
  Updates turned off for Ichor in Android's settings, the notification stays as on older Android,
  and **Settings → Alerts** offers to turn them back on.
- **Live Activities (iOS):** the same runs show on the Lock Screen and in the Dynamic Island: the
  step, a bar where the run counts, a config try's countdown, the same buttons, then the result
  (gone 15 minutes later). With the app lock on, the activity names no node, version or cluster.
  iOS updates it only while Ichor runs: once Ichor is suspended it shows the last step and when
  it was true, and the "Keep Ichor open" notification still asks you to come back. With Live
  Activities turned off in Settings › Ichor, nothing changes.

## Capacity

**Kubernetes → Capacity** (also linked from the checkup's capacity card) answers "can one more fit,
and what goes if a node goes down?":

- **Free room** for the cluster and per node: CPU, memory and pod slots left by requests (the
  scheduler's view), with each node's memory requests and live usage as two bars when
  metrics-server answers, and a mark on a node whose pods' memory limits exceed it.
- **Disk:** ephemeral storage left by requests, and each node's free disk as its kubelet reports
  it, with a DiskPressure or "disk low" (under 15% free) mark; a workload near its ephemeral
  storage limit, which the kubelet evicts once it goes over, is flagged. With Settings → Alerts →
  Node storage on, the background monitor also alerts when a node's disk crosses the warning or
  critical threshold or the node reports DiskPressure, on clusters added from a kubeconfig too.
- **N+1:** whether the pods of any one node would fit on the others, or which node would leave
  pods Pending.
- **Workloads, the first to go first:** lowest priority first, those with no PriorityClass flagged,
  each with its numeric priority, QoS class, risk (OOM-killed or near its memory or ephemeral storage limit, evicted
  first as BestEffort, no memory limit) and how many more replicas of its size fit today.
- **What if a node goes down:** a node, several picked together, or the worst one, is lost in a
  simulation of the scheduler: where its pods land, which lower priority pods they preempt, which
  stay Pending, then what to scale down, lowest priority first, within PodDisruptionBudgets and
  never a `system-*` class. A suggestion opens the object's scale dialog; nothing is scaled from
  this screen. It is an estimate by requests: affinity, topology spread and volume node affinity
  are not modelled, and the sheet says so.

## Policies

**Kubernetes → Policies** shows the admission policies of the cluster, Kyverno policies and OPA
Gatekeeper constraints in one list, to answer "is a policy blocking this rollout, and can I relax
it?" in two taps. The entry shows only on a cluster running one of them:

- **The engines:** each Kyverno or Gatekeeper controller ready or not, and what its webhook does
  while the engine is down: `Fail` refuses every request it covers (an outage blocks
  deployments), `Ignore` lets them through unchecked. With both engines, each row says which one
  it belongs to.
- **The policies:** not ready ones first, then those in **Enforce** mode (a request that breaks a
  rule is refused) before **Warn** (Gatekeeper: it is let through with a warning) and **Audit**
  mode (it is let through and only reported), each with its failing, warning and passing counts
  from the policy reports, or a constraint's violations from Gatekeeper's last audit. A search narrows the
  list, and a namespace keeps its own policies and the cluster-wide ones that checked something
  there (or are not ready), each with its counts in that namespace.
- **One policy:** its rules, why it is not ready, and the newest resources it fails with
  Kyverno's message; a Pod, Deployment or other well-known kind opens its object screen. A
  Gatekeeper constraint shows its kind, when the audit last ran, and the violations Gatekeeper
  kept (20 by default, its `--constraint-violations-limit`) out of the total.
- **Audit or Enforce:** a Kyverno policy's sheet switches it to **Audit** (to let a hotfix
  through) and back to **Enforce**, its rules' own `failureAction` with it. Audit asks you to type
  the policy's name; Enforce asks a plain confirm. When Argo CD or Flux applies the policy, the
  confirmation says its next sync puts the previous mode back. A policy whose rules mix the two modes is
  warned that every rule takes the new one, and that switching back does not restore the mix.

A cluster without either engine says so; credentials that cannot read the policy reports still show
the policies, with their counts at zero and the reason.

## Autoscaling

**Kubernetes → Autoscaling** shows everything that scales the cluster, to answer "is this service
stuck at its max, is KEDA paused, what does the recommender want, is the Karpenter pool at its
limit?" in two taps:

- **Needs attention:** every HPA at its max or limited, a paused or failing KEDA ScaledObject, a
  VPA without a recommendation yet, a pool at its limit, and a pending, drifted or disrupting
  NodeClaim — each opening its detail sheet.
- **Horizontal (HPA):** where the replica count sits between its bounds, the metrics it scales on
  (current against target), and the AbleToScale / ScalingActive / ScalingLimited conditions. An
  HPA KEDA created is linked to its ScaledObject instead of shown twice.
- **KEDA:** the ScaledObjects with their triggers (a query, a topic, a cron window — never a
  secret), their fallback, and the pause annotations; the ScaledJobs next to them.
- **Vertical (VPA):** per container, the live requests against what the recommender suggests,
  with the lower and upper bounds. No recommendation yet says so, not zero.
- **Node pools (Karpenter):** each pool's usage against its limits, its disruption budgets, and
  its NodeClaims with their instance type and state.
- **Node pools (EKS):** on an EKS cluster, each managed node group's desired size against its
  minimum and maximum, Kubernetes version and AMI release, capacity type, instance types, the
  cluster's nodes in it, and AWS' health issues. A group at its maximum, with a health issue or
  not ACTIVE is listed under Needs attention. Read with the cluster's own AWS sign-in
  ([IAM actions](clusters.md)); not shown on other clusters. **Change size…** on a group sets its
  desired, minimum and maximum size after its name is typed, then follows the update AWS runs
  until it ends. A group one minor behind the control plane carries a "behind the control
  plane" badge; **Upgrade…** on its sheet moves it to the control plane's Kubernetes version, or
  to the latest node image (AMI release) of its own version. AWS replaces every node of the
  group one at a time and evicts its pods; **Force** (off by default) deletes the pods a
  disruption budget protects when they cannot be evicted. The group's name is typed to confirm,
  and the update is followed like a size change: a pod AWS could not evict is named. A group with
  a custom AMI gets no node image choice (its image changes through its launch template), and a
  group that is updating gets none.
- **Control plane (EKS):** the first row of "Node pools (EKS)" shows the control plane's
  Kubernetes version and what comes next: "upgrade to 1.35 available", "up to date", or the
  upgrade running with its status. Its sheet is the plan before anything starts: the current and
  next version (EKS upgrades one minor at a time), the end of standard support when AWS says it,
  the blockers (the cluster is not active, an update is already running, node groups are still
  behind the current version), the sentence "This takes 20 to 40 minutes and cannot be undone or
  cancelled", and the node groups to upgrade afterwards from their own sheets. **Upgrade…**
  starts only without a blocker, after the cluster's name is typed. AWS runs the upgrade; the
  sheet reads its status every 30 s while it is open, and a moment when the API server does not
  answer is not taken for a failure. Closing the app does not stop it: the next plan finds the
  running update again and the sheet goes on following it.
- **Node pools (GKE):** on a GKE cluster, each node pool's node count against its autoscaling
  bounds (or "Autoscaling off"), Kubernetes version, machine type, image type, spot or
  on-demand, status, and Google's error message when it has one. Read-only: no size change or
  upgrade from the phone. A pool at its maximum, with an error or not RUNNING is listed under
  Needs attention. Read with the cluster's own Google sign-in ([permission](clusters.md)); the
  cluster is found in its project by the API server address, so one reached through a proxy or
  another address says "not found in project".

A group the cluster does not run (KEDA, VPA, Karpenter) collapses to one "not installed" line;
credentials that cannot read one group show the reason in that group's header only.

The workload sheet names the autoscaler that owns the replica count — "HPA web-hpa · 3 of
1–5", or "KEDA worker-so · paused at 0" — with a tap through to the Autoscaling screen, and
the list marks autoscaled workloads with an "auto" badge.

**Pause and resume KEDA, raise an HPA ceiling.** The two fixes made at 3 a.m. are one tap from
the sheets. On a ScaledObject, **Pause at…** sets `autoscaling.keda.sh/paused-replicas` (KEDA
scales the workload to that count and stops), **Hold current count** sets
`autoscaling.keda.sh/paused: "true"`, and **Resume scaling** removes both. On an HPA, **Edit
min/max** sets `minReplicas` and `maxReplicas`; Save stays off while max is below min, and min
cannot go under 1. An HPA KEDA created is not edited: KEDA would put its bounds back, so the sheet
points to the ScaledObject's `minReplicaCount` / `maxReplicaCount` instead.

## Virtual machines

**Kubernetes → Virtual machines** shows the KubeVirt virtual machines of the cluster ("Harvester"
in the title on a Harvester cluster), to answer "which VM is down, where does it run, is it
still importing its disk?" and act on it from the phone. The entry shows only on a cluster that
serves KubeVirt.

For the virtual machines a Talos 1.15 node runs itself, without Kubernetes, see
[Talos virtual machines](virtual-machines.md).

- **The list:** counts by state (running, stopped, failing, migrating, importing), then each VM
  failing first with KubeVirt's status, its node, first address and guest OS, and a line for a
  disk import ("Importing win11-root 62.00%") or a live migration ("Migrating worker-2 →
  worker-3"). It follows a VM on its way (starting, stopping, migrating) every few seconds.
- **A VM's sheet:** run strategy, resources, addresses, conditions, disks and the latest
  migration, then **Start**, **Stop**, **Restart**, **Pause** / **Unpause** and **Migrate**,
  each enabled only when the VM's state allows it and the credentials may. Stop and restart ask
  for the VM's name typed; stop can skip the guest's grace period, and says when it writes
  `runStrategy: Halted` into the spec (a GitOps tool may set it back on its next sync).

- **Its serial console:** **Console** on a running VM's sheet opens the guest's serial console
  in the app's terminal, like `virtctl console` (get on `virtualmachineinstances/console` in
  subresources.kubevirt.io). The guest must send its console to ttyS0 (or hvc0); one viewer at
  a time, so opening it elsewhere (another phone, `virtctl console`) disconnects the app. On
  Android the console keeps running when you leave the screen, like a pod's shell; on iOS it
  ends with the screen. Each open is in the audit log (`vm-console`).

A cluster without KubeVirt says so.

## Crossplane

**Kubernetes → Crossplane** (the button appears when the cluster runs Crossplane) shows the
control plane's packages (providers, configurations, functions, with their Installed and Healthy
state and the pull error), the APIs its XRDs define (scope, claim kind, compositions), and every
composite resource, claim and managed resource with its Ready and Synced conditions — problems
first, with a filter and a search, and the Synced message (the cloud API's error) on the row.
Tapping a row opens the object's summary (conditions, events, YAML).

A composite or managed resource's menu (Android) or swipe and long-press actions (iOS) offer
three reversible actions, each a plain confirmation and an entry in the activity log:

- **Pause** (`crossplane.io/paused: "true"`): the provider stops calling the cloud API while a
  `ReconcileError` is looked into. A paused resource cannot be deleted, and pausing a composite
  leaves its composed resources reconciling.
- **Resume** removes the annotation.
- **Reconcile now** (`crossplane.io/reconcile-requested-at`) reconciles it at once instead of at
  the next poll. Providers built on crossplane-runtime 2.3+ (and Crossplane 2.3+ for composites)
  handle the annotation and record it in `status.lastHandledReconcileAt`; older ones do not read
  it, but the annotation changing is still an update their watch reacts to, so the request queues
  a reconcile there too, without that status line. The app says "requested", not "done".

The actions are off, with the reason, for credentials that may not patch the object (`os:admin`).
A claim is changed through its composite; deleting stays with the object screen's delete.

## Tailscale

**Kubernetes → Tailscale** (the button appears when the cluster runs the Tailscale operator)
shows the operator, every connector (subnet routes, exit node, app connector, tailnet IPs and
devices), proxy group (type, devices, the kube-apiserver URL), proxy class (and who uses it) and
the tailnet nameserver — problems first, with the operator's reason. Tapping a row opens the
object's summary; nothing is changed here (os:admin).

## Cluster lifecycle (Cluster API, Sidero Metal)

**Kubernetes → Cluster lifecycle** (the button appears on a management cluster that runs
Cluster API or Sidero Metal) shows the workload clusters with their phase, control plane and
workers ready of desired, endpoint and Kubernetes versions; their machines grouped by cluster,
control plane first, with phase, node, version, addresses and a "stuck since" when one has not
moved for half an hour; the machine deployments with their replicas; and, with Sidero Metal,
the bare-metal servers (accepted, cordoned, in use, clean, power, server classes, CPU and
memory) and how many servers each server class has free. Problems come first, with the failure
or the conditions that are not True. Tapping a row opens the object's summary; nothing is
changed here (os:admin).

## Argo CD app icons

Ichor names an Argo CD app's logo from its Helm chart, its name or the images it runs. An app it
cannot recognise, such as a personal project or an internal service, gets a monogram; give it a
logo with the `ichor.levis.name/icon` annotation on the Application:

| Value | Example | Shown |
|---|---|---|
| An icon name: a bundled logo or any [Dashboard Icons](https://github.com/homarr-labs/dashboard-icons) slug | `grafana` | The bundled logo, else downloaded from jsDelivr when *Download missing app icons* is on |
| An `https://` link to a PNG, WebP, JPEG or GIF | `https://git.example.org/logo.png` | Downloaded when *Download missing app icons* is on, then kept in the app's cache |
| The image inline, base64, 64 KiB at most | `data:image/png;base64,iVBORw0…` | Always: nothing is downloaded |

```yaml
apiVersion: argoproj.io/v1alpha1
kind: Application
metadata:
  name: my-site
  namespace: argocd
  annotations:
    ichor.levis.name/icon: https://git.example.org/my-site/logo.png
spec:
  # …
```

Or on an existing app:

```sh
kubectl -n argocd annotate application my-site ichor.levis.name/icon=https://git.example.org/my-site/logo.png
# inline: no request at all, the logo travels with the Application
kubectl -n argocd annotate application my-site \
  ichor.levis.name/icon="data:image/png;base64,$(base64 -w0 logo.png)"
```

The annotation wins over Ichor's own guess. A label of the same name works too, but label values
are short, so a label can only hold an icon name. An invalid value (plain `http://`, a link with a
password, SVG, which neither app can draw, or an image over 64 KiB) is ignored and the app keeps its
usual icon. A downloaded logo is cached under its URL: change the URL (e.g. `?v=2`) to refresh it.
Only the link itself is requested, without cookies and without following redirects; the server it
points to sees the phone's IP address.
