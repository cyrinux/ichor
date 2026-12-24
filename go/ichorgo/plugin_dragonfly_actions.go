package ichorgo

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"net/url"

	"github.com/cyrinux/ichor/go/plugin"
)

// The Dragonfly plugin's Fail over now on an instance's row (native:dragonfly-fail-over). The
// object deleted is not the row's: it is the instance's master pod, found here.

// dragonflyFailOverPod is what the fail over reads of a pod.
type dragonflyFailOverPod struct {
	Metadata struct {
		Name              string            `json:"name"`
		UID               string            `json:"uid"`
		DeletionTimestamp string            `json:"deletionTimestamp"`
		Labels            map[string]string `json:"labels"`
	} `json:"metadata"`
	Status struct {
		Phase             string `json:"phase"`
		ContainerStatuses []struct {
			Ready bool `json:"ready"`
		} `json:"containerStatuses"`
		Conditions []struct {
			Type   string `json:"type"`
			Status string `json:"status"`
		} `json:"conditions"`
	} `json:"status"`
}

// canTakeOver: a ready replica that is not going away and not still loading the master's
// dataset, as the plugin's readyReplicas counts them.
func (p dragonflyFailOverPod) canTakeOver() bool {
	if p.Metadata.Labels["role"] != "replica" || p.Metadata.DeletionTimestamp != "" ||
		p.Status.Phase != "Running" || len(p.Status.ContainerStatuses) == 0 {
		return false
	}

	for _, c := range p.Status.ContainerStatuses {
		if !c.Ready {
			return false
		}
	}

	for _, c := range p.Status.Conditions {
		if c.Type == "dragonflydb.io/replication-ready" && c.Status != "True" {
			return false
		}
	}

	return true
}

// runDragonflyFailOver deletes the master pod of the instance target, pinned to its uid: the
// operator promotes the most up-to-date ready replica. The pods are read again here, for the
// uid and because the replica may have gone since enabledWhen was checked.
func runDragonflyFailOver(ctx context.Context, k *kubeClient, _ *plugin.Compiled, target, _ map[string]any) error {
	meta := mapAt(target, "metadata")
	namespace, name := stringAt(meta, "namespace"), stringAt(meta, "name")
	pods := scopedPath("/api/v1", namespace, "pods")

	var list kubeList[dragonflyFailOverPod]

	selector := url.QueryEscape("app.kubernetes.io/name=dragonfly,app=" + name)
	if err := getList(ctx, k, pods+"?labelSelector="+selector, &list); err != nil {
		return err
	}

	var (
		masters  []dragonflyFailOverPod
		replicas int
	)

	for _, p := range list.Items {
		switch {
		case p.Metadata.Labels["role"] == "master":
			masters = append(masters, p)
		case p.canTakeOver():
			replicas++
		}
	}

	if len(masters) != 1 || replicas == 0 || masters[0].Metadata.UID == "" || masters[0].Metadata.DeletionTimestamp != "" {
		return &kubeAPIError{
			Code: http.StatusConflict, Reason: "ActionDisabled",
			Message: fmt.Sprintf("Dragonfly %s changed since it was checked: it needs one master and a ready replica", name),
		}
	}

	master := masters[0].Metadata

	body, err := json.Marshal(map[string]any{
		"apiVersion": "v1", "kind": "DeleteOptions", "propagationPolicy": "Background",
		"preconditions": map[string]any{"uid": master.UID},
	})
	if err != nil {
		return err
	}

	return k.do(ctx, http.MethodDelete, pods+"/"+url.PathEscape(master.Name), "application/json", body, nil)
}
