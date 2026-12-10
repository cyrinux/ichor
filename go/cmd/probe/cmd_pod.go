package main

import (
	"flag"

	"github.com/cyrinux/ichor/go/ichorgo"
)

// One Kubernetes pod: its usage and its actions.
var podCommands = []command{
	{name: "top-pod", args: "NAMESPACE POD", run: func(e env) (out string, err error) {
		out, err = ichorgo.KubeTopPod(e.cfg, e.context, e.kubeServer, flag.Arg(1), flag.Arg(2))

		return out, err
	}},
	{name: "pod-actions", args: "NAMESPACE POD [CLIENT_JSON]", run: func(e env) (out string, err error) {
		// pod-actions NAMESPACE POD [CLIENT_JSON]: the pod's action catalogue, read from the
		// cluster; CLIENT_JSON as the apps send it, e.g. {"platform":"android","ai":true}.
		out, err = ichorgo.KubePodActions(e.cfg, e.context, e.kubeServer, flag.Arg(1), flag.Arg(2), "", flag.Arg(3))

		return out, err
	}},
}
