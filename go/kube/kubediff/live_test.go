package kubediff

import (
	"fmt"
	"reflect"
	"strings"
	"testing"
)

// deployment is a small object whose image, replicas and annotations a test varies.
func deployment(replicas any, image string, annotations map[string]any) map[string]any {
	return map[string]any{
		"apiVersion": "apps/v1", "kind": "Deployment",
		"metadata": map[string]any{"name": "web", "namespace": "shop", "annotations": annotations},
		"spec": map[string]any{
			"replicas": replicas,
			"template": map[string]any{"containers": []any{map[string]any{"name": "app", "image": image}}},
		},
	}
}

func TestLiveChanges(t *testing.T) {
	wanted := deployment(2.0, "app:1.2", map[string]any{"team": "a"})
	live := deployment(3.0, "app:1.3", map[string]any{"team": "a", "added": "live"})

	want := []LiveChange{
		{Path: []string{"spec", "replicas"}, Label: "spec.replicas", Wanted: "2", Live: "3", Type: "int"},
		{Path: []string{"spec", "template", "containers", "name=app", "image"}, Label: "spec.template.containers[app].image", Wanted: "app:1.2", Live: "app:1.3", Type: "str"},
	}

	for name, masker := range map[string]*Masker{"no masker": nil, "masker": NewMasker()} {
		if got := LiveChanges(live, wanted, masker); !reflect.DeepEqual(got, want) {
			t.Errorf("%s: %+v, want %+v", name, got, want)
		}
	}

	if got := LiveChanges(nil, wanted, nil); got != nil {
		t.Errorf("no live object: %+v", got)
	}

	if got := LiveChanges(live, nil, nil); got != nil {
		t.Errorf("no wanted object: %+v", got)
	}
}

// What is kept goes to Git in clear: neither a Secret, on either side, nor a value holding a
// Secret's, on either side, is ever listed.
func TestLiveChangesNeverListSecrets(t *testing.T) {
	secret := map[string]any{"kind": "Secret", "data": map[string]any{"k": "b2xk"}}
	other := map[string]any{"kind": "Secret", "data": map[string]any{"k": "bmV3"}}
	plain := map[string]any{"kind": "ConfigMap", "data": map[string]any{"k": "x"}}

	for name, pair := range map[string][2]map[string]any{"both": {secret, other}, "live only": {secret, plain}, "wanted only": {plain, secret}} {
		if got := LiveChanges(pair[0], pair[1], nil); got != nil {
			t.Errorf("Secret %s: %+v", name, got)
		}
	}

	masker := NewMasker()
	masker.Add("hunter22")

	open, holds := deployment(1.0, "app:1", nil), deployment(1.0, "app:hunter22", nil)
	if got := LiveChanges(open, holds, masker); got != nil {
		t.Errorf("a Secret value wanted: %+v", got)
	}

	if got := LiveChanges(holds, open, masker); got != nil {
		t.Errorf("a Secret value live: %+v", got)
	}
}

func TestLiveChangesSkipWhatTheServerOwns(t *testing.T) {
	object := func(v string) map[string]any {
		return map[string]any{
			"apiVersion": v, "kind": "Kind" + v, "status": map[string]any{"phase": v},
			"metadata": map[string]any{
				"name": v, "uid": v, "resourceVersion": v, "labels": map[string]any{"name": v},
				"annotations": map[string]any{
					"kubectl.kubernetes.io/last-applied-configuration": v, "deployment.kubernetes.io/revision": v, "note": v,
				},
			},
			// The same keys elsewhere are the object's own.
			"spec": map[string]any{"name": v, "status": v, "annotations": map[string]any{"deployment.kubernetes.io/revision": v}},
		}
	}

	var labels []string
	for _, c := range LiveChanges(object("b"), object("a"), nil) {
		labels = append(labels, c.Label)
	}

	want := []string{"metadata.annotations.note", "metadata.labels.name", "spec.annotations.deployment.kubernetes.io/revision", "spec.name", "spec.status"}
	if !reflect.DeepEqual(labels, want) {
		t.Errorf("%q, want %q", labels, want)
	}
}

func TestLiveChangesInLists(t *testing.T) {
	item := func(name, v string) any { return map[string]any{"name": name, "v": v} }

	cases := []struct {
		name         string
		wanted, live []any
		labels       []string
	}{
		{"named items match by name", []any{item("a", "1"), item("b", "1")}, []any{item("b", "2"), item("x", "1"), item("a", "1")}, []string{"l[b].v"}},
		{"a repeated name falls back to the index", []any{item("a", "1"), item("a", "1")}, []any{item("a", "1"), item("a", "2")}, []string{"l[1].v"}},
		{"plain items match by index", []any{"x", "y"}, []any{"x", "z"}, []string{"l[1]"}},
		{"another length is not compared", []any{"x"}, []any{"z", "x"}, nil},
	}

	for _, c := range cases {
		var labels []string
		for _, ch := range LiveChanges(map[string]any{"l": c.live}, map[string]any{"l": c.wanted}, nil) {
			labels = append(labels, ch.Label)
		}

		if !reflect.DeepEqual(labels, c.labels) {
			t.Errorf("%s: %q, want %q", c.name, labels, c.labels)
		}
	}
}

func TestLiveChangesAreBounded(t *testing.T) {
	wanted, live := map[string]any{}, map[string]any{}
	for i := range MaxLiveChanges + 5 {
		wanted[fmt.Sprintf("k%03d", i)], live[fmt.Sprintf("k%03d", i)] = "a", "b"
	}

	if got := len(LiveChanges(live, wanted, nil)); got != MaxLiveChanges {
		t.Errorf("%d changes, want %d", got, MaxLiveChanges)
	}
}

func TestKeepScalarTyped(t *testing.T) {
	cases := []struct {
		in        any
		text, typ string
		ok        bool
	}{
		{"x", "x", "str", true},
		{strings.Repeat("x", 1024), strings.Repeat("x", 1024), "str", true},
		{strings.Repeat("x", 1025), "", "", false},
		{"a\nb", "", "", false},
		{true, "true", "bool", true},
		{7, "7", "int", true},
		{int64(8), "8", "int", true},
		{-9.0, "-9", "int", true},
		{0.5, "0.5", "float", true},
		{1e15, "1e+15", "float", true},
		{-1e15, "-1e+15", "float", true},
		{nil, "", "", false},
	}

	for _, c := range cases {
		if text, typ, ok := keepScalarTyped(c.in); text != c.text || typ != c.typ || ok != c.ok {
			t.Errorf("%v: %q, %q, %v", c.in, text, typ, ok)
		}
	}
}
