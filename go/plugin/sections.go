package plugin

import (
	"cmp"
	"slices"
	"strconv"
	"strings"

	"github.com/cyrinux/ichor/go/plugin/expr"
)

// section renders one primitive of a row's detail; conditions, relations, badges and text
// with nothing to show are left out (ok false).
func (r *renderer) section(where string, s Section, el element) (TreeSection, bool) {
	out := TreeSection{Type: s.Type}

	switch s.Type {
	case "keyValues":
		out.Items = r.keyValues(where, s.Items, el.env)
	case "badges":
		badges := r.badgeItems(where, s.Items, el.env)
		if len(badges) == 0 {
			return out, false
		}

		out.Items = badges
	case "gauge":
		r.gauge(where, s, el.env, &out)
	case "conditions":
		conds := r.conditions(el.env.Object)
		if len(conds) == 0 {
			return out, false
		}

		out.Items = conds
	case "relations":
		rels := r.relations(where, s.Items, el.env)
		if len(rels) == 0 {
			return out, false
		}

		out.Items = rels
	case "table":
		return r.table(where, s, el), true
	case "text":
		// A quoted text the template gives (cond ? "words" : ""), as a row's status text.
		out.Text = r.tr(r.template(where+".text", s.Text, el.env))
		if out.Text == "" {
			return out, false
		}

		out.Tone = r.tone(where+".tone", s.Tone, el.env, "")
		out.Mono = s.Mono
	case "actions":
		out.Items = r.actionItems(s.Items, el)
	}

	return out, true
}

func (r *renderer) keyValues(where string, items []Item, env expr.Env) []TreeItem {
	out := make([]TreeItem, 0, len(items))

	for i, it := range items {
		at := where + ".items[" + strconv.Itoa(i) + "]"
		out = append(out, TreeItem{
			Label: r.tr(it.Label), Value: r.text(at+".value", it.Value, env),
			Tone: r.tone(at+".tone", it.Tone, env, ""), Mono: it.Mono,
		})
	}

	return out
}

func (r *renderer) badgeItems(where string, items []Item, env expr.Env) []TreeItem {
	out := make([]TreeItem, 0, len(items))

	for i, it := range items {
		if b, ok := r.badge(where+".items["+strconv.Itoa(i)+"]", it, env); ok {
			out = append(out, TreeItem{Label: b.Label, Value: b.Value, Tone: b.Tone})
		}
	}

	return out
}

// gauge is a value out of a max; its text is the template, else the two values in unit.
func (r *renderer) gauge(where string, s Section, env expr.Env, out *TreeSection) {
	value, _ := number(r.eval(where+".value", s.Value, env))
	limit, _ := number(r.eval(where+".max", s.Max, env))

	out.Label, out.Value, out.Max, out.Unit = r.tr(s.Label), &value, &limit, s.Unit
	out.Tone = r.tone(where+".tone", s.Tone, env, "ok")
	out.Text = r.template(where+".text", s.Text, env)

	if out.Text != "" {
		return
	}

	switch s.Unit {
	case "bytes":
		out.Text = formatBytes(value) + " / " + formatBytes(limit)
	case "percent":
		out.Text = r.display(value) + "%"
	default:
		out.Text = strings.TrimSpace(r.display(value) + " / " + r.display(limit) + " " + s.Unit)
	}
}

func formatBytes(n float64) string {
	fn, _ := expr.Library("bytes")
	v, _ := fn.Call(expr.Ctx{}, []expr.Value{n})

	return expr.Display(v)
}

// conditions are the object's status.conditions, toned by the Go core's reading.
func (r *renderer) conditions(obj any) []TreeCondItem {
	m, _ := obj.(map[string]any)
	status, _ := m["status"].(map[string]any)
	list, _ := status["conditions"].([]any)

	toTime, _ := expr.Library("time")
	out := make([]TreeCondItem, 0, len(list))

	for _, item := range list {
		c, ok := item.(map[string]any)
		if !ok || c["type"] == nil {
			continue
		}

		tone := "unknown"
		if r.in.Heuristics != nil {
			tone = r.in.Heuristics.ConditionTone(c)
		}

		at := c["lastTransitionTime"]
		if at == nil {
			at = c["lastUpdateTime"]
		}

		when, _ := toTime.Call(expr.Ctx{}, []expr.Value{at})
		ms, _ := when.(int64)

		out = append(out, TreeCondItem{
			Type: expr.Display(c["type"]), Status: expr.Display(c["status"]), Reason: expr.Display(c["reason"]),
			Message: expr.Display(c["message"]), Tone: tone, LastTransition: ms,
		})
	}

	return out
}

// relations are the related objects the items name (one object, or a list of them); an item
// whose object is absent is left out.
func (r *renderer) relations(where string, items []Item, env expr.Env) []TreeItem {
	var out []TreeItem

	for i, it := range items {
		at := where + ".items[" + strconv.Itoa(i) + "]"

		for _, v := range elementsOf(r.eval(at+".ref", it.Ref, env)) {
			if ref := r.refOf(v); ref != nil {
				out = append(out, TreeItem{Label: r.tr(it.Label), Ref: ref, Text: r.text(at+".text", it.Text, env)})
			}
		}
	}

	return out
}

// table walks its resource or data service, keeping what its where holds for (left being the
// object of row, the card's row). Without a where it is the same in every row: rendered once.
func (r *renderer) table(where string, s Section, row element) TreeSection {
	key := where + "\x00" + s.From
	if t, ok := r.tables[key]; ok {
		return t
	}

	res, ds := r.source(s.From)
	out := TreeSection{Type: "table", Columns: make([]TreeColumn, len(s.Columns)), Rows: [][]string{}}

	for i, col := range s.Columns {
		out.Columns[i] = TreeColumn{Label: r.tr(col.Label)}
	}

	els := r.elements(res, ds)
	if !s.Where.IsZero() {
		els = slices.DeleteFunc(els, func(el element) bool {
			el.env.Left = row.env.Object

			return !expr.Truthy(r.eval(where+".where", s.Where, el.env))
		})
	}

	r.sortElements(where, s.Sort, els)

	for _, el := range els {
		cells := make([]string, len(s.Columns))
		for i, col := range s.Columns {
			cells[i] = r.cell(where+".columns["+strconv.Itoa(i)+"].value", col.Value, el.env)
		}

		out.Rows = append(out.Rows, cells)
	}

	if s.Where.IsZero() {
		r.tables[key] = out
	}

	return out
}

// cell is a table cell's text, translated when it is a word the column's expression quotes
// (cond ? "Ready" : "Not ready"); a value read from the object stays as it is.
func (r *renderer) cell(where string, e Expr, env expr.Env) string {
	text := r.text(where, e, env)
	for _, m := range quotedText.FindAllStringSubmatch(e.Src, -1) {
		if m[1] == text {
			return r.tr(text)
		}
	}

	return text
}

// source resolves a from as the compiler does: dataServices.<name>, a resource, else a bare
// data service name.
func (r *renderer) source(from string) (res, ds string) {
	if name, ok := strings.CutPrefix(from, "dataServices."); ok {
		return "", name
	}

	if _, ok := r.c.Plugin.Resources[from]; ok {
		return from, ""
	}

	return "", from
}

// actionItems are the buttons: enabled by enabledWhen, with the reason when not. Whether the
// account may run them is set afterwards (Tree.SetAllowed). A row whose resource's ref opens
// another object gives each button the row's own object as its target: the apps run the
// action on it, not on the object the row opens.
func (r *renderer) actionItems(items []Item, el element) []TreeAction {
	env := el.env
	target := r.ownRef(el.obj)
	out := make([]TreeAction, 0, len(items))

	for _, it := range items {
		a, ok := r.c.Plugin.Actions[it.Action]
		if !ok {
			continue
		}

		at := "actions." + it.Action
		ta := TreeAction{ID: it.Action, Label: r.tr(a.Label), Enabled: true, Confirm: cmp.Or(a.Confirm, "plain")}
		if target != nil && el.obj.res == a.On {
			ta.Target = target
		}

		if !a.EnabledWhen.IsZero() {
			ta.Enabled = expr.Truthy(r.eval(at+".enabledWhen", a.EnabledWhen, env))
		}

		if !ta.Enabled {
			ta.DisabledReason = r.template(at+".disabledReason", a.DisabledReason, env)
		}

		for _, p := range a.Params {
			ta.Params = append(ta.Params, TreeParam{Name: p.Name, Label: r.tr(p.Label), Type: p.Type, Values: p.Values, Default: p.Default})
		}

		out = append(out, ta)
	}

	return out
}

// ownRef is o's own identity when its resource's ref opens another object, nil otherwise (the
// row's ref is then o itself).
func (r *renderer) ownRef(o *object) *Ref {
	if o == nil {
		return nil
	}

	decl := r.c.Plugin.Resources[o.res]
	if decl.Ref.IsZero() {
		return nil
	}

	meta, _ := o.raw["metadata"].(map[string]any)
	ref := &Ref{Group: decl.Group, Version: r.version(o.res), Resource: decl.Resource, Kind: decl.Kind}
	ref.Namespace, _ = meta["namespace"].(string)
	ref.Name, _ = meta["name"].(string)

	return ref
}

// findings are one per object a finding's when holds for, in file order.
func (r *renderer) findings() []TreeFind {
	out := []TreeFind{}

	for i, f := range r.c.Plugin.Findings {
		where := "findings[" + strconv.Itoa(i) + "]"

		for _, o := range r.objects[f.From] {
			env := r.objectEnv(o)
			if !expr.Truthy(r.eval(where+".when", f.When, env)) {
				continue
			}

			// name and namespace are the object's own, also when its ref opens another one.
			meta, _ := o.raw["metadata"].(map[string]any)
			name, _ := meta["name"].(string)
			namespace, _ := meta["namespace"].(string)
			env.Vars = map[string]expr.Value{"name": name, "namespace": namespace, "message": o.message, "reason": o.reason}
			ref := r.refOf(o.raw)

			out = append(out, TreeFind{
				ID: f.ID, Severity: f.Severity, Ref: ref, Opens: f.Opens,
				Title:  r.template(where+".title", f.Title, env),
				Detail: r.template(where+".detail", f.Detail, env),
			})
		}
	}

	return out
}
