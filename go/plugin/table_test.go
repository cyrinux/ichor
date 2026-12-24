package plugin

import (
	"fmt"
	"strings"
	"testing"
)

// tablePlugin lists each server with a table section: %s are the table's extra keys.
const tablePlugin = `schemaVersion: ichor.dev/plugin/v1alpha1
id: tables
name: Tables
detect:
  - group: tables.dev
resources:
  server: { group: tables.dev, version: v1, resource: servers, kind: Server, scope: Namespaced }
  pod: { group: "", version: v1, resource: pods, kind: Pod, scope: Namespaced }
fields:
  pod:
    rank: '$.metadata.labels.role == "main" ? 0 : 1'
cards:
  summary:
    title: '"Tables"'
  servers:
    from: server
    row:
      title: $.metadata.name
      detail:
        - type: table
          from: pod
%s
          columns:
            - { label: "Pod", value: $.metadata.name }
            - { label: "Role", value: 'fields.rank == 0 ? "main" : "spare"' }
samples:
  server:
    - metadata: { name: a, namespace: demo }
    - metadata: { name: b, namespace: demo }
    - metadata: { name: c, namespace: demo }
  pod:
    - metadata: { name: a-0, namespace: demo, labels: { app: a, role: spare } }
    - metadata: { name: main, namespace: demo, labels: { app: b, role: main } }
    - metadata: { name: a-1, namespace: demo, labels: { app: a, role: main } }
i18n:
  fr: { "main": "principal", "spare": "secours" }
`

func renderTables(t *testing.T, extra, locale string) string {
	t.Helper()

	c, err := CompileSource("tables.yaml", fmt.Appendf(nil, tablePlugin, extra))
	if err != nil {
		t.Fatal(err)
	}

	tree, errs := Render(c, SamplesInput(c, locale, stubHeuristics{}, renderNow), renderNow)
	if len(errs) != 0 {
		t.Fatalf("errors %+v", errs)
	}

	var out []string
	for _, row := range tree.Cards[0].Rows {
		out = append(out, fmt.Sprint(row.Title, row.Detail[0].Rows))
	}

	return strings.Join(out, " ")
}

// A where keeps each card row's own elements (left), in the order of sort; without one every
// row shows the same table. A quoted word is translated, a name spelled the same is not.
func TestTableWhereAndSort(t *testing.T) {
	const where = "          where: $.metadata.labels.app == left.metadata.name\n"

	for _, tt := range []struct{ name, extra, locale, want string }{
		{"no where", "", "", "a[[a-0 spare] [main main] [a-1 main]] b[[a-0 spare] [main main] [a-1 main]] c[[a-0 spare] [main main] [a-1 main]]"},
		{"where", where, "", "a[[a-0 spare] [a-1 main]] b[[main main]] c[]"},
		{"where and sort", where + "          sort: [fields.rank, $.metadata.name]", "", "a[[a-1 main] [a-0 spare]] b[[main main]] c[]"},
		{"sort alone", "          sort: [$.metadata.name desc]", "", "a[[main main] [a-1 main] [a-0 spare]] b[[main main] [a-1 main] [a-0 spare]] c[[main main] [a-1 main] [a-0 spare]]"},
		{"translated", where, "fr", "a[[a-0 secours] [a-1 principal]] b[[main principal]] c[]"},
	} {
		if got := renderTables(t, tt.extra, tt.locale); got != tt.want {
			t.Errorf("%s: %s, want %s", tt.name, got, tt.want)
		}
	}
}

// where must be a condition over known names, sort takes known fields and not left, and
// neither goes with another section type.
func TestTableWhereAndSortRefused(t *testing.T) {
	for _, tt := range []struct{ src, path string }{
		{fmt.Sprintf(tablePlugin, `          where: '"yes"'`), "detail[0].where"},
		{fmt.Sprintf(tablePlugin, "          where: fields.nope == 1"), "detail[0].where"},
		{fmt.Sprintf(tablePlugin, "          sort: [fields.nope]"), "detail[0].sort[0]"},
		{fmt.Sprintf(tablePlugin, "          sort: [left.metadata.name]"), "detail[0].sort[0]"},
		{strings.Replace(fmt.Sprintf(tablePlugin, ""), "      detail:\n", "      detail:\n        - { type: conditions, where: 1 == 1 }\n", 1), "detail[0].where"},
		{strings.Replace(fmt.Sprintf(tablePlugin, ""), "      detail:\n", "      detail:\n        - { type: conditions, sort: [now] }\n", 1), "detail[0].sort"},
	} {
		if _, err := CompileSource("tables.yaml", []byte(tt.src)); err == nil || !strings.Contains(err.Error(), tt.path) {
			t.Errorf("%s: got %v", tt.path, err)
		}
	}
}

// The words a cell quotes are texts to translate, as a row's status text.
func TestTableCellLabels(t *testing.T) {
	p, err := Load("tables.yaml", fmt.Appendf(nil, tablePlugin, ""))
	if err != nil {
		t.Fatal(err)
	}

	got := strings.Join(uniqueTexts(labelRefs(p)), ",")
	if got != "Pod,Role,main,spare" {
		t.Errorf("labels %s", got)
	}
}
