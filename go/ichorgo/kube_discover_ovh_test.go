package ichorgo

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"sync"
	"testing"
)

const (
	ovhKubeTestID     = "sample-id"
	ovhKubeTestSecret = "sample-kube-secret"
)

// fakeOVHKube is the Managed Kubernetes part of OVHcloud's API: projects p-one and p-two
// hold clusters, p-hidden refuses the listing.
type fakeOVHKube struct {
	mu        sync.Mutex
	projects  string
	refuseAll bool
	posted    []string
}

type ovhKubeTestCluster struct {
	project, id, name, region, status string
	refuse                            bool
}

var ovhKubeTestClusters = []ovhKubeTestCluster{
	{project: "p-one", id: "k1", name: "web", region: "GRA7", status: "READY"},
	{project: "p-one", id: "k2", name: "build", region: "GRA7", status: "INSTALLING"},
	{project: "p-two", id: "k3", name: "edge", region: "BHS5", status: "READY", refuse: true},
	{project: "p-two", id: "k4", name: "web", region: "DE1", status: "READY"},
}

func ovhKubeTestServer(c ovhKubeTestCluster) string {
	return "https://" + c.id + "." + strings.ToLower(c.region) + ".k8s.example.test"
}

func startFakeOVHKube(t *testing.T, f *fakeOVHKube) {
	t.Helper()

	srv := httptest.NewServer(http.HandlerFunc(f.handle))
	t.Cleanup(srv.Close)

	client, sites := cloudHTTP, ovhSites
	cloudHTTP = func() *http.Client { return srv.Client() }
	site := ovhSite{api: srv.URL + "/1.0", token: srv.URL + "/token", catalog: "FR"}
	ovhSites = map[string]ovhSite{ovhSiteEU: site, ovhSiteUS: site}

	t.Cleanup(func() { cloudHTTP, ovhSites = client, sites })
}

func (f *fakeOVHKube) handle(w http.ResponseWriter, r *http.Request) {
	f.mu.Lock()
	defer f.mu.Unlock()

	if r.URL.Path == "/token" {
		id, secret, _ := r.BasicAuth()
		if id != ovhKubeTestID || secret != ovhKubeTestSecret {
			ovhFail(w, http.StatusUnauthorized, "bad secret "+secret)

			return
		}

		fmt.Fprint(w, `{"access_token":"kube-token","expires_in":3600}`)

		return
	}

	if r.Header.Get("Authorization") != "Bearer kube-token" {
		ovhFail(w, http.StatusUnauthorized, "no token")

		return
	}

	path := strings.TrimPrefix(r.URL.Path, "/1.0")

	switch {
	case path == "/cloud/project":
		fmt.Fprint(w, f.projects)
	case path == "/cloud/project/p-hidden/kube" || f.refuseAll && strings.HasSuffix(path, "/kube"):
		ovhFail(w, http.StatusForbidden, "This call has not been granted")
	case strings.HasSuffix(path, "/kube"):
		ids := []string{}

		for _, c := range ovhKubeTestClusters {
			if path == "/cloud/project/"+c.project+"/kube" {
				ids = append(ids, c.id)
			}
		}

		js, _ := json.Marshal(ids)
		_, _ = w.Write(js)
	default:
		f.cluster(w, r, path)
	}
}

func (f *fakeOVHKube) cluster(w http.ResponseWriter, r *http.Request, path string) {
	for _, c := range ovhKubeTestClusters {
		base := "/cloud/project/" + c.project + "/kube/" + c.id

		switch {
		case r.Method == http.MethodGet && path == base:
			fmt.Fprintf(w, `{"id":%q,"name":%q,"region":%q,"status":%q,"url":%q,"version":"1.31"}`,
				c.id, c.name, c.region, c.status, ovhKubeTestServer(c))

			return
		case r.Method == http.MethodPost && path == base+"/kubeconfig":
			f.posted = append(f.posted, c.id)

			if c.refuse {
				ovhFail(w, http.StatusForbidden, "This call has not been granted")

				return
			}

			cfg := fmt.Sprintf("apiVersion: v1\nkind: Config\nclusters:\n- name: %[1]s\n  cluster:\n    server: %[2]s\n    certificate-authority-data: Q0E=\n"+
				"users:\n- name: kubernetes-admin-%[1]s\n  user:\n    client-certificate-data: Q0VSVA==\n    client-key-data: S0VZ\n"+
				"contexts:\n- name: kubernetes-admin@%[1]s\n  context:\n    cluster: %[1]s\n    user: kubernetes-admin-%[1]s\ncurrent-context: kubernetes-admin@%[1]s\n",
				c.name, ovhKubeTestServer(c))
			js, _ := json.Marshal(map[string]string{"content": cfg})
			_, _ = w.Write(js)

			return
		}
	}

	ovhFail(w, http.StatusNotFound, path)
}

func ovhKubeSecrets(extra map[string]string) string {
	s := map[string]string{ovhFieldClientID: ovhKubeTestID, ovhFieldClientSecret: ovhKubeTestSecret}
	for k, v := range extra {
		s[k] = v
	}

	js, _ := json.Marshal(s)

	return string(js)
}

func TestDiscoverOVH(t *testing.T) {
	f := &fakeOVHKube{projects: `["p-one","p-two","p-hidden"]`}
	startFakeOVHKube(t, f)

	out, err := DiscoverClusters(discoverOVH, ovhKubeSecrets(nil))
	if err != nil {
		t.Fatal(err)
	}

	doc, err := loadKubeconfigDoc(out)
	if err != nil {
		t.Fatal(err)
	}

	if got := doc.sortedNames(); !slices.Equal(got, []string{"web.de1.ovh", "web.gra7.ovh"}) {
		t.Fatalf("contexts %v", got)
	}

	for name, server := range map[string]string{
		"web.gra7.ovh": ovhKubeTestServer(ovhKubeTestClusters[0]),
		"web.de1.ovh":  ovhKubeTestServer(ovhKubeTestClusters[3]),
	} {
		single, err := doc.single(name)
		if err != nil {
			t.Fatal(err)
		}

		if single.Clusters[0].Cluster.Server != server || single.Users[0].User.ClientKeyData != "S0VZ" {
			t.Errorf("%s: %+v %+v", name, single.Clusters[0], single.Users[0].User.ClientCertificateData)
		}
	}

	if slices.Contains(f.posted, "k2") {
		t.Error("asked a kubeconfig of an installing cluster")
	}
}

func TestDiscoverOVHProjects(t *testing.T) {
	startFakeOVHKube(t, &fakeOVHKube{projects: `["p-one","p-two"]`})

	out, err := DiscoverClusters(discoverOVH, ovhKubeSecrets(map[string]string{ovhFieldProjects: " p-two, ", ovhFieldEndpoint: "us"}))
	if err != nil {
		t.Fatal(err)
	}

	doc, err := loadKubeconfigDoc(out)
	if err != nil {
		t.Fatal(err)
	}

	if got := doc.sortedNames(); !slices.Equal(got, []string{"web.de1.ovh"}) {
		t.Fatalf("contexts %v", got)
	}

	_, err = DiscoverClusters(discoverOVH, ovhKubeSecrets(map[string]string{ovhFieldProjects: "p-one p-nope"}))
	if err == nil || !strings.Contains(err.Error(), `project "p-nope" is not visible`) {
		t.Fatalf("unknown project: %v", err)
	}
}

func TestDiscoverOVHFails(t *testing.T) {
	for name, tc := range map[string]struct {
		projects  string
		refuseAll bool
		secrets   string
		want      string
	}{
		"refused":    {projects: `["p-one"]`, refuseAll: true, secrets: ovhKubeSecrets(nil), want: "IAM policy"},
		"empty":      {projects: `["p-empty"]`, secrets: ovhKubeSecrets(nil), want: "no cluster found with this service account"},
		"no project": {projects: `[]`, secrets: ovhKubeSecrets(nil), want: "sees no Public Cloud project"},
		"bad secret": {projects: `["p-one"]`, secrets: ovhKubeSecrets(map[string]string{ovhFieldClientSecret: "wrong-secret-value"}), want: "check its id and secret"},
		"no secret":  {projects: `["p-one"]`, secrets: `{"ovhClientId":"x"}`, want: "service account"},
		"bad region": {projects: `["p-one"]`, secrets: ovhKubeSecrets(map[string]string{ovhFieldEndpoint: "mars"}), want: "eu, ca, us"},
	} {
		t.Run(name, func(t *testing.T) {
			startFakeOVHKube(t, &fakeOVHKube{projects: tc.projects, refuseAll: tc.refuseAll})

			_, err := DiscoverClusters(discoverOVH, tc.secrets)
			if err == nil || !strings.Contains(err.Error(), tc.want) {
				t.Fatalf("got %v, want %q", err, tc.want)
			}

			if strings.Contains(err.Error(), "secret-value") || strings.Contains(err.Error(), ovhKubeTestSecret) {
				t.Fatalf("secret in error: %v", err)
			}
		})
	}
}

func TestOVHKubePolicy(t *testing.T) {
	for endpoint, urn := range map[string]string{
		"":     "urn:v1:eu:resource:publicCloudProject:PROJECT_ID",
		"eu":   "urn:v1:eu:resource:publicCloudProject:PROJECT_ID",
		"ca":   "urn:v1:ca:resource:publicCloudProject:PROJECT_ID",
		"us":   "urn:v1:us:resource:publicCloudProject:PROJECT_ID",
		"mars": "urn:v1:eu:resource:publicCloudProject:PROJECT_ID",
	} {
		var p struct {
			Name        string `json:"name"`
			Permissions struct {
				Allow []struct {
					Action string `json:"action"`
				} `json:"allow"`
			} `json:"permissions"`
			Resources []struct {
				URN string `json:"urn"`
			} `json:"resources"`
		}

		if err := json.Unmarshal([]byte(OVHKubePolicy(endpoint, "")), &p); err != nil {
			t.Fatal(err)
		}

		actions := []string{}
		for _, a := range p.Permissions.Allow {
			actions = append(actions, a.Action)
		}

		want := []string{"publicCloudProject:apiovh:get", "publicCloudProject:apiovh:kube/get", "publicCloudProject:apiovh:kube/kubeconfig/create"}
		if p.Name != "ichor-list-clusters" || !slices.Equal(actions, want) || len(p.Resources) != 1 || p.Resources[0].URN != urn {
			t.Errorf("%q: %+v", endpoint, p)
		}
	}

	if !strings.Contains(OVHKubePolicy("ca", " scratch "), "urn:v1:ca:resource:publicCloudProject:scratch") {
		t.Error("project not in the policy")
	}
}
