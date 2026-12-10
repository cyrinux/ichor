package ichorgo

import (
	"context"
	"encoding/json"
	"fmt"
	"strings"
	"sync"
)

// The pod action catalogue: which actions a pod has, in which order and whether the
// credentials may run each. Both apps render this list and nothing else, so every pod surface
// (row menu, pod sheet, object screen) offers the same actions. An action is listed when it
// applies to the pod; refused by RBAC it stays listed, disabled, with what was refused.

// The catalogue's groups, in the order the apps show them.
const (
	podGroupObserve  = "observe"
	podGroupAct      = "act"
	podGroupNavigate = "navigate"
	podGroupShare    = "share"
	podGroupDanger   = "danger"
)

// podWhyTerminating disables Delete while the pod is already going away.
const podWhyTerminating = "terminating"

// podActionsClient is what the app tells about itself: its platform ("android", "ios"),
// whether AI diagnosis is on and whether the cluster has a logs backend.
type podActionsClient struct {
	Platform    string `json:"platform"`
	AI          bool   `json:"ai"`
	LogsBackend bool   `json:"logsBackend"`
}

// podActionTarget is where openOwner and openNode lead.
type podActionTarget struct {
	Kind      string `json:"kind"`
	Namespace string `json:"namespace,omitempty"`
	Name      string `json:"name"`
}

// podAction is one action of a pod. Denied is the refused permission, nil when allowed; Why
// is a reason that is not RBAC's (podWhyTerminating); Unknown: the review could not be asked.
type podAction struct {
	ID          string           `json:"id"`
	Group       string           `json:"group"`
	Enabled     bool             `json:"enabled"`
	Destructive bool             `json:"destructive"`
	Unknown     bool             `json:"unknown"`
	Denied      *kubeAccess      `json:"denied,omitempty"`
	Why         string           `json:"why,omitempty"`
	Target      *podActionTarget `json:"target,omitempty"`
}

// podActionList is a pod's actions; Found false: the pod is gone, Pod is nil.
type podActionList struct {
	Namespace string      `json:"namespace"`
	Name      string      `json:"name"`
	Found     bool        `json:"found"`
	Pod       *kubePod    `json:"pod,omitempty"`
	Actions   []podAction `json:"actions"`
}

// podFacts is what the catalogue's conditions read.
type podFacts struct {
	pod    kubePod
	found  bool
	flows  bool // the cluster has a flow source
	client podActionsClient
	owner  *podActionTarget
}

// podActionRow is one action of the catalogue: access names the kubeActionChecks any one of
// which allows it (none: nothing to ask); whenGone keeps it for a pod that no longer exists.
type podActionRow struct {
	id, group   string
	access      []string
	destructive bool
	whenGone    bool
	applies     func(podFacts) bool
}

func always(podFacts) bool { return true }

// podActionCatalogue is every pod action, in the order the apps list them.
var podActionCatalogue = []podActionRow{
	{id: "logs", group: podGroupObserve, access: []string{"podLogs"}, applies: always},
	{id: "previousLogs", group: podGroupObserve, access: []string{"podLogs"}, applies: func(f podFacts) bool { return f.pod.Restarts > 0 }},
	{id: "events", group: podGroupObserve, access: []string{"podEvents"}, whenGone: true, applies: always},
	{id: "explain", group: podGroupObserve, applies: func(f podFacts) bool { return f.client.AI && (!f.pod.Healthy || f.pod.Restarts > 0) }},
	{id: "logSearch", group: podGroupObserve, whenGone: true, applies: func(f podFacts) bool { return f.client.LogsBackend }},
	{id: "liveFlows", group: podGroupObserve, applies: func(f podFacts) bool { return f.flows }},
	{id: "shell", group: podGroupAct, access: []string{"execPod", "debugPod"}, applies: always},
	{id: "portForward", group: podGroupAct, access: []string{"portForwardPod"}, applies: always},
	{id: "yaml", group: podGroupAct, access: []string{"getPod"}, applies: always},
	{id: "openOwner", group: podGroupNavigate, applies: func(f podFacts) bool { return f.owner != nil }},
	{id: "openNode", group: podGroupNavigate, applies: func(f podFacts) bool { return f.pod.Node != "" }},
	{id: "pin", group: podGroupShare, whenGone: true, applies: always},
	{id: "share", group: podGroupShare, whenGone: true, applies: always},
	{id: "copyName", group: podGroupShare, whenGone: true, applies: always},
	{id: "addToHome", group: podGroupShare, applies: func(f podFacts) bool { return f.client.Platform == "android" }},
	{id: "delete", group: podGroupDanger, access: []string{"deletePod"}, destructive: true, applies: always},
}

// KubePodActions lists a pod's actions, ordered, each with whether the credentials may run it
// (os:admin): {"namespace","name","found","pod":{...as KubePod},"actions":[{"id","group",
// "enabled","destructive","unknown","denied":{...as KubeActionAccess},"why","target":{"kind",
// "namespace","name"}}]}. podJSON is the pod as KubePod or KubePodsPage returned it, "" to read
// it (one GET). clientJSON is {"platform":"android"|"ios","ai":bool,"logsBackend":bool}, ""
// for all false. The permissions come from the KubeActionAccess cache: no review is asked twice.
// kubeServer: see KubePods.
func KubePodActions(configYAML, contextName, kubeServer, namespace, name, podJSON, clientJSON string) (out string, err error) {
	defer maskResult(&out, &err)

	contextName = unmaskContext(configYAML, contextName)
	namespace, name = privacy.revealNamespace(strings.TrimSpace(namespace)), privacy.revealName(strings.TrimSpace(name))

	if err := validateKubeName("pod", namespace, name); err != nil {
		return "", err
	}

	client, err := parsePodActionsClient(clientJSON)
	if err != nil {
		return "", err
	}

	given, err := parseGivenPod(podJSON, namespace, name)
	if err != nil {
		return "", err
	}

	target := kubeTarget{configYAML, contextName, kubeServer}

	return kubeReadJSON(target,
		func() podActionList { return demoPodActions(namespace, name, given, client) },
		func(ctx context.Context, k *kubeClient) (podActionList, error) {
			return readPodActions(ctx, k, target, namespace, name, given, client)
		})
}

func parsePodActionsClient(clientJSON string) (podActionsClient, error) {
	var client podActionsClient

	if strings.TrimSpace(clientJSON) == "" {
		return client, nil
	}

	if err := json.Unmarshal([]byte(clientJSON), &client); err != nil {
		return podActionsClient{}, fmt.Errorf("client: %w", err)
	}

	return client, nil
}

// parseGivenPod is the pod the app passed, nil when none: unknown fields are ignored and a
// Table row without containers is taken. Its names arrive masked in screenshot mode: the pod
// is the one asked about, its node and owner are revealed like the arguments.
func parseGivenPod(podJSON, namespace, name string) (*kubePod, error) {
	if strings.TrimSpace(podJSON) == "" {
		return nil, nil
	}

	var p kubePod
	if err := json.Unmarshal([]byte(podJSON), &p); err != nil {
		return nil, fmt.Errorf("pod: %w", err)
	}

	p.Namespace, p.Name = namespace, name
	p.Node = privacy.reveal(p.Node)

	if kind, owner, ok := strings.Cut(p.Owner, "/"); ok {
		p.Owner = kind + "/" + privacy.revealName(owner)
	}

	if p.Images == nil {
		p.Images = []string{}
	}

	if p.ContainerNames == nil {
		p.ContainerNames = []string{}
	}

	return &p, nil
}

// podFlowSources keeps per cluster whether it has a flow source, for accessCacheTTL.
var podFlowSources = newTTLCache[bool](accessCacheTTL, nil)

// readPodActions reads the pod (unless given), the namespace's access and the flow source at
// once: a phone pays each round trip.
func readPodActions(ctx context.Context, k *kubeClient, target kubeTarget, namespace, name string, given *kubePod, client podActionsClient) (podActionList, error) {
	var (
		access  kubeActionAccess
		flows   bool
		pod     kubePod
		found   = given != nil
		podErr  error
		wg      sync.WaitGroup
		cluster = target.key()
	)

	if given != nil {
		pod = *given
	}

	wg.Go(func() {
		access, _ = actionAccess.get(cluster+"\x00"+namespace, func() (kubeActionAccess, error) {
			return readActionAccess(ctx, k, namespace), nil
		})
	})
	wg.Go(func() {
		// A failed read lists no live flows; it is not kept, the next call asks again.
		flows, _ = podFlowSources.get(cluster, func() (bool, error) {
			s, err := readFlowSource(ctx, k)

			return s.Installed && s.Hubble, err
		})
	})

	if given == nil {
		wg.Go(func() { pod, found, podErr = readOnePod(ctx, k, namespace, name) })
	}

	wg.Wait()

	if podErr != nil {
		return podActionList{}, podErr
	}

	if found && given == nil {
		learnPodNames([]kubePod{pod})
	}

	return buildPodActions(namespace, name, podFactsOf(pod, found, flows, client), access), nil
}

// readOnePod reads the pod; found false when it is gone.
func readOnePod(ctx context.Context, k *kubeClient, namespace, name string) (kubePod, bool, error) {
	var obj podObject
	if err := k.get(ctx, podPath(namespace, name), &obj); err != nil {
		if isNotFound(err) {
			return kubePod{}, false, nil
		}

		return kubePod{}, false, err
	}

	return mapPod(obj), true, nil
}

// podFactsOf gathers the catalogue's inputs; the owner resolves to its workload.
func podFactsOf(pod kubePod, found, flows bool, client podActionsClient) podFacts {
	f := podFacts{pod: pod, found: found, flows: flows, client: client}

	if ref, ok := ownerWorkload(pod.Namespace, pod.Owner); ok && found {
		f.owner = &podActionTarget{Kind: ref.kind.kind, Namespace: ref.namespace, Name: ref.name}
		privacy.learnNames([]string{ref.name})
	}

	return f
}

// buildPodActions applies the catalogue to a pod: the rows that apply, each enabled unless
// access refuses it (or a non-RBAC reason does).
func buildPodActions(namespace, name string, f podFacts, access kubeActionAccess) podActionList {
	out := podActionList{Namespace: namespace, Name: name, Found: f.found, Actions: []podAction{}}

	if f.found {
		pod := f.pod
		out.Pod = &pod
	}

	for _, row := range podActionCatalogue {
		if (!f.found && !row.whenGone) || !row.applies(f) {
			continue
		}

		a := podAction{ID: row.id, Group: row.group, Destructive: row.destructive}
		a.Enabled, a.Unknown, a.Denied = podActionAccess(access, row.access)

		switch row.id {
		case "openOwner":
			a.Target = f.owner
		case "openNode":
			a.Target = &podActionTarget{Kind: "Node", Name: f.pod.Node}
		case "delete":
			if f.pod.Status == "Terminating" {
				a.Enabled, a.Why = false, podWhyTerminating
			}
		}

		out.Actions = append(out.Actions, a)
	}

	return out
}

// podActionAccess is the rule: allowed or unknown enables the action (unknown when the review
// could not be asked, or the check is missing); refused disables it with the first refusal.
// Any one of names allowing it is enough (a shell is an exec or a debug container).
func podActionAccess(access kubeActionAccess, names []string) (enabled, unknown bool, denied *kubeAccess) {
	if len(names) == 0 {
		return true, false, nil
	}

	for _, name := range names {
		a, ok := access.Actions[name]
		if !ok {
			return true, true, nil
		}

		if a.Allowed {
			return true, a.Unknown, nil
		}

		if denied == nil {
			refused := a
			denied = &refused
		}
	}

	return false, false, denied
}

// demoPodActions is the demo's answer: every action enabled (the demo refuses the mutations
// itself), live flows listed (the demo runs Cilium).
func demoPodActions(namespace, name string, given *kubePod, client podActionsClient) podActionList {
	pod, found := kubePod{}, false

	if given != nil {
		pod, found = *given, true
	} else {
		for _, p := range demoPods() {
			if p.Namespace == namespace && p.Name == name {
				pod, found = p, true

				break
			}
		}
	}

	return buildPodActions(namespace, name, podFactsOf(pod, found, true, client), allowAll(namespace))
}
