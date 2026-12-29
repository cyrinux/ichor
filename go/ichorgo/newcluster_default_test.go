package ichorgo

import (
	"testing"

	"github.com/siderolabs/talos/pkg/machinery/constants"
)

func TestDefaultKubernetesVersionSkipsPreReleases(t *testing.T) {
	tests := []struct{ machinery, want string }{
		{"1.37.1", "1.37.1"},
		{"1.38.2", "1.38.2"},
		{"1.38.0-rc.0", lastStableKubernetes},
		{"1.38.0-beta.1", lastStableKubernetes},
	}

	for _, tt := range tests {
		if got := defaultKubernetesVersion(tt.machinery); got != tt.want {
			t.Errorf("defaultKubernetesVersion(%q) = %q, want %q", tt.machinery, got, tt.want)
		}
	}

	if got := defaultKubernetesVersion(constants.DefaultKubernetesVersion); !kubeVersionOK(got) {
		t.Errorf("the default for new clusters is %q, not a stable 1.x.y", got)
	}

	// A final machinery tag defaults to a stable Kubernetes: the fallback is not used then.
	if got := defaultKubernetesVersion(constants.DefaultKubernetesVersion); got != constants.DefaultKubernetesVersion {
		t.Errorf("machinery %q default fell back to %q", constants.DefaultKubernetesVersion, got)
	}

	if lastStableKubernetes != "1.38.0" {
		t.Errorf("lastStableKubernetes = %q, want machinery v1.15.0's default 1.38.0", lastStableKubernetes)
	}
}
