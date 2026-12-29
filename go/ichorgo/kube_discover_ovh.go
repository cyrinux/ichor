package ichorgo

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"slices"
	"strings"
)

// OVHcloud Managed Kubernetes discovery: the IAM service account the add-node flow uses
// (OAuth2 client credentials) lists the account's Public Cloud projects, their clusters, and
// asks each one for its kubeconfig. That kubeconfig carries the admin user's client
// certificate, so the added contexts need no sign-in and no refresh, like Rancher's.
// See https://eu.api.ovh.com/1.0/cloud.json (/cloud/project/{serviceName}/kube).

const (
	discoverOVH = "ovh"

	// ovhFieldEndpoint is eu (default), ca or us; ovhFieldProjects the optional project ids,
	// separated by commas or spaces ("" reads every project the account sees).
	ovhFieldEndpoint     = "ovhEndpoint"
	ovhFieldClientID     = "ovhClientId"
	ovhFieldClientSecret = "ovhClientSecret"
	ovhFieldProjects     = "ovhProjects"

	ovhDiscoverMaxProjects = 50
	ovhDiscoverMaxClusters = 200
)

// ovhKubeUnusable are the cluster states with no API server to talk to.
var ovhKubeUnusable = []string{"INSTALLING", "DELETING", "DELETED", "SUSPENDING", "SUSPENDED"}

// ovhKubeCluster is the part of cloud.kube.Cluster the discovery reads.
type ovhKubeCluster struct {
	Name   string `json:"name"`
	Region string `json:"region"`
	Status string `json:"status"`
}

// discoverOVHClusters returns a kubeconfig of every usable cluster the service account sees,
// one context each, named <name>.<region>.ovh. A project or cluster that refuses (403, 404)
// is skipped; when nothing was found the first refusal is the answer, as it names the policy.
func discoverOVHClusters(ctx context.Context, s map[string]string) (string, error) {
	c, err := newOVHClientFor(s[ovhFieldEndpoint], s[ovhFieldClientID], s[ovhFieldClientSecret], "")
	if err != nil {
		return "", err
	}

	projects, err := ovhDiscoverProjects(ctx, c, s[ovhFieldProjects])
	if err != nil {
		return "", err
	}

	discoveryProgress.projects.Store(int64(len(projects)))

	scan := ovhKubeScan{client: c}

	for _, project := range projects {
		if err := scan.project(ctx, project); err != nil {
			return "", err
		}

		discoveryProgress.scanned.Add(1)
	}

	switch {
	case scan.merged != "":
		return scan.merged, nil
	case scan.refused != nil:
		return "", scan.refused
	}

	return "", errors.New("no cluster found with this service account")
}

// ovhDiscoverProjects is the projects to read: the ones asked, each of which the account
// must see, else all it sees; at most ovhDiscoverMaxProjects.
func ovhDiscoverProjects(ctx context.Context, c *ovhClient, asked string) ([]string, error) {
	var visible []string
	if err := c.do(ctx, http.MethodGet, "/cloud/project", nil, &visible); err != nil {
		return nil, err
	}

	if len(visible) == 0 {
		return nil, errors.New("this service account sees no Public Cloud project: check its IAM policy")
	}

	projects := visible

	if wanted := strings.FieldsFunc(asked, func(r rune) bool { return r == ',' || r == ' ' }); len(wanted) > 0 {
		for _, p := range wanted {
			if !slices.Contains(visible, p) {
				return nil, fmt.Errorf("project %q is not visible to this service account", p)
			}
		}

		projects = slices.Compact(slices.Sorted(slices.Values(wanted)))
	}

	return projects[:min(len(projects), ovhDiscoverMaxProjects)], nil
}

// ovhKubeScan collects the kubeconfigs of one discovery.
type ovhKubeScan struct {
	client   *ovhClient
	merged   string
	refused  error
	clusters int
}

// skip notes a refusal a project or cluster answered; any other error ends the discovery.
func (s *ovhKubeScan) skip(err error) error {
	var e *ovhError
	if !errors.As(err, &e) || (e.status != http.StatusForbidden && e.status != http.StatusNotFound) {
		return err
	}

	if s.refused == nil {
		s.refused = err
	}

	return nil
}

// project merges the usable clusters of one project.
func (s *ovhKubeScan) project(ctx context.Context, project string) error {
	defer discoveryProgress.reading(project)()

	base := "/cloud/project/" + url.PathEscape(project) + "/kube"

	var ids []string
	if err := s.client.do(ctx, http.MethodGet, base, nil, &ids); err != nil {
		return s.skip(err)
	}

	for _, id := range ids {
		if s.clusters >= ovhDiscoverMaxClusters {
			return nil
		}

		s.clusters++

		if err := s.cluster(ctx, base+"/"+url.PathEscape(id), id); err != nil {
			return err
		}
	}

	return nil
}

// cluster merges one cluster's kubeconfig, its context renamed <name>.<region>.ovh.
func (s *ovhKubeScan) cluster(ctx context.Context, path, id string) error {
	var info ovhKubeCluster
	if err := s.client.do(ctx, http.MethodGet, path, nil, &info); err != nil {
		return s.skip(err)
	}

	if slices.Contains(ovhKubeUnusable, strings.ToUpper(info.Status)) {
		return nil
	}

	var answer struct {
		Content string `json:"content"`
	}

	if err := s.client.do(ctx, http.MethodPost, path+"/kubeconfig", nil, &answer); err != nil {
		return s.skip(err)
	}

	name := cmp.Or(info.Name, id) + "." + strings.ToLower(info.Region) + ".ovh"

	renamed, ok := renamedOVHKubeconfig(answer.Content, name)
	if !ok {
		return nil
	}

	merged, err := mergeDiscovered(s.merged, renamed)
	if err != nil {
		return err
	}

	s.merged = merged

	discoveryProgress.clusters.Add(1)
	discoveryProgress.addFound(name)

	return nil
}

// renamedOVHKubeconfig is the current context of an OVHcloud kubeconfig (kubernetes-admin@
// <name>) alone, named name; false for one the app cannot read.
func renamedOVHKubeconfig(content, name string) (string, bool) {
	doc, err := loadKubeconfigDoc(content)
	if err != nil {
		return "", false
	}

	single, err := doc.single(doc.currentName())
	if err != nil {
		return "", false
	}

	out, err := encodeKubeconfigDoc(renamedKubeContext(single, name))

	return out, err == nil
}

// OVHKubePolicy is the read-only IAM policy the discovery needs (endpoint eu, ca or us; ""
// and anything else is eu), on one project ("" prints a placeholder). JSON, pasted at
// OVHcloud like OVHServiceAccountPolicy's.
func OVHKubePolicy(endpoint, project string) string {
	project = cmp.Or(strings.TrimSpace(project), "PROJECT_ID")

	site := strings.ToLower(strings.TrimSpace(endpoint))
	if site != ovhSiteCA && site != ovhSiteUS {
		site = ovhSiteEU
	}

	allow := []map[string]string{}
	for _, action := range []string{"get", "kube/get", "kube/kubeconfig/create"} {
		allow = append(allow, map[string]string{"action": "publicCloudProject:apiovh:" + action})
	}

	// A map of plain values: it always encodes.
	out, _ := toJSON(map[string]any{ //nolint:errcheck
		"name":        "ichor-list-clusters",
		"description": "List the Managed Kubernetes clusters of one project and read their kubeconfig",
		"identities":  []string{"SERVICE_ACCOUNT_URN"},
		"permissions": map[string]any{"allow": allow},
		"resources":   []map[string]string{{"urn": "urn:v1:" + site + ":resource:publicCloudProject:" + project}},
	})

	return out
}
