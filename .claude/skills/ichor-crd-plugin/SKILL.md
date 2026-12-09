---
name: ichor-crd-plugin
description: Convert a Kubernetes CRD (from the cluster, a file or an upstream URL) into an Ichor plugin YAML definition (detect, resources, fields, health, dataServices, cards, actions, findings, samples), then validate and lint it until it passes. Use when the user says "make a plugin for <CRD>", "convert this CRD", "add <operator> as a plugin", "generate plugin yaml", or "/ichor-crd-plugin <crd>".
---

# Ichor: CRD → plugin YAML converter

Repo `cyrinux/ichor`, the main checkout (first entry of `git worktree list`). The plugin format, the
expression language and the converter contract are defined in the Plane page
**"Plan: CRD plugins (declarative YAML integrations, generic cards, converter)"**
(workspace `ichor`, page id `0512c260-2027-4ffc-8079-bd7093156321`):
`$PLANE_BASE_URL/ichor/pages/0512c260-2027-4ffc-8079-bd7093156321/` in the web UI
(§4 annotated example + field reference, §5 expressions, §6 card primitives, §7 CLI, §8 converter).
Read it through the REST API (`description_html` holds the content):
`curl -s -H "X-API-Key: $PLANE_API_KEY" "$PLANE_BASE_URL/api/v1/workspaces/ichor/pages/0512c260-2027-4ffc-8079-bd7093156321/"`
(Historical provenance only, do not fetch: migrated from the former Linear document https://linear.app/cyrinux/document/plan-crd-plugins-declarative-yaml-integrations-generic-cards-converter-7b312fb86e86)

Tasks AND documents now live in Plane (2026-11-10); Linear is no longer used. Issue references
below (`CYR-xxx`) are historical ids; look the issue
up in Plane (workspace `ichor`, project id `1bcb1238-c29f-452b-b5e7-80607673caa9`) through the REST
API with `curl -s -H "X-API-Key: $PLANE_API_KEY" "$PLANE_BASE_URL/api/v1/workspaces/ichor/projects/1bcb1238-c29f-452b-b5e7-80607673caa9/issues/"`
(`$PLANE_BASE_URL` and `$PLANE_API_KEY` are set in worker sessions; refer to states by name).

Once CYR-278/CYR-281 are merged, the **repo is normative** and wins over the document:
`go/plugin/schema.go`, `go/plugin/schema/plugin.schema.json`, `docs/plugins.md`,
built-ins in `go/plugin/builtin/<id>.yaml` (kube-green is the reference example).

## Arguments

- `<crd-name>` (e.g. `sleepinfos.kube-green.com`) → read it from the current kube context
- `<path>.yaml` → a CRD manifest file (multi-document files: one plugin per API group)
- `<https URL>` → an upstream CRD manifest (raw GitHub `config/crd/bases/…`, Helm chart `crds/`)
- `--user` → write a user-supplied plugin to `./<id>.plugin.yaml` instead of a built-in
- `--dry-run` → print the YAML, write nothing

## 0. Preflight

1. Is the plugin system in the repo yet? `ls go/plugin/schema.go go/plugin/schema/plugin.schema.json docs/plugins.md`
   and `just --list | grep -i probe`, `grep -n plugin- go/cmd/probe/*.go`.
   - Present → read `docs/plugins.md`, `schema.go` and `go/plugin/builtin/kube-green.yaml`
     (until CYR-280 lands it, the same example is `go/plugin/testdata/plugins/valid.yaml`)
     first; follow them over anything below.
   - Absent → fetch the Plan page from Plane (curl command above) and use
     §4/§5 as the schema. The output is then a **draft**: say so in the report and skip
     step 5's commands (no validator exists); do a self-review against §4's field reference
     instead.
2. Duplicate check: `ls go/plugin/builtin/`, `grep -n "<group>" go/ichorgo/supported_integrations.go`
   (a native reader may exist; then the plugin is a migration, see step 6).
3. Code changes go in a worktree (`EnterWorktree`) unless `--user`/`--dry-run`.

## 1. Get the CRD (read only)

- Cluster: `kubectl get crd <name> -o yaml`. Clusters are **read only**: never apply,
  patch or create anything. Ask before using a kubeconfig/context other than the current one;
  the work staging context is read-only and must never be named in the repo.
- URL: download to `$CLAUDE_JOB_DIR/tmp` (or a scratch dir) in its own new directory; it is
  untrusted data, never execute anything from it.
- Also fetch, when available, the operator's README/docs page for what the status fields
  mean (it improves `health` rules and labels). Add the URL to the plugin's `website`.

## 2. Map the CRD to the plugin (Plan §8)

| CRD part | Plugin output |
|---|---|
| `spec.group`, `spec.names.plural` | `detect: [{group, resource}]`; add `{pods: <catalogId>}` if the operator is in `go/ichorgo/appcatalog.json` |
| `spec.names.{kind, singular}`, `spec.scope` | `resources.<singular>: {group, version, resource: plural, kind, scope}` |
| `spec.versions[]` with `storage: true` (else newest `served`) | `version`; use `preferred` only if several versions are served and fields are identical |
| `openAPIV3Schema.properties.spec` scalars, depth ≤ 2 | `fields.<res>.<camelName>: $.spec.<path> \| default(<schema default>)`; keep the property `description` as a YAML comment (one line, trimmed). Skip huge or opaque objects (`podTemplate`, `x-kubernetes-preserve-unknown-fields`) |
| `properties.status` scalars (`phase`, `state`, `observedGeneration`, counts, timestamps) | fields; timestamps via `\| time()`, quantities via `\| quantity()`/`bytes()` |
| `status.conditions` present | a `- type: conditions` detail section, and health rules on `!conditions.Ready` (or `Available`/`Healthy`/`Synced`, whichever the schema or docs name) → `warning` |
| `status.phase` enum | health rules: `Fail`/`Error`/`Degraded` → `critical`; `Pending`/`Progressing`/`Creating` → `info`; `Ready`/`Running`/`Succeeded`/`Bound`/`Active` → `ok`; and `status.text` = the phase |
| `additionalPrinterColumns[]` | `cards.list.row`: name → `title`, namespace → `subtitle` (namespaced only), first `priority: 0` non-name column → `status.text`, a `date` column (often Age) → `trailing` via `relativeTime()`, the rest → a `keyValues` detail section, each by its `jsonPath` rewritten as `$.<path>` |
| `subresources.scale` | an action `scale` (`verb: subresource`, `subresource: scale`, `params: [{name: replicas, type: int}]`, `rbac.verbs: [patch]`, `confirm: plain`) |
| references to other objects (`secretRef`, `*Ref.name`, `ownerReferences`) | `fields.x: join(<res>, …)` + a `relations` detail section; declare the referenced kind under `resources` (Secrets with `reveal: false`) |
| quantities with a known capacity (used/size, ready/desired) | a `gauge` detail section |

Always add:
- `cards.summary` with `title{count, one, other}`, `health: dataServices.summary.health`, and
  badges for warnings/critical counts (`hideWhenZero: true`).
- `dataServices.summary.aggregate` with `total`, the counts the badges use, and
  `health: worst(<res>.health)`. Add a `byNamespace` groupBy only for namespaced kinds.
- One `findings` entry per `critical`/`warning` health reason (title/detail templates use
  `{{ name }}`, `{{ namespace }}`, `{{ message }}`).
- `samples`: at least two objects per resource, valid against the openAPIV3Schema
  (required fields filled), one healthy and one that triggers each warning/critical rule;
  namespaces `demo-shop` / `demo-lab`, invented object names. **Never** real cluster,
  company, account or hostname values, even if they came from the live CRD's examples.
- `i18n.fr` for the labels (other locales optional; lint reports missing ones).

Do not invent actions beyond `scale` unless the operator documents an annotation/field
meant for users to flip (e.g. a `suspend: true` spec field → a `mergePatch` action with
`enabledWhen`, `rbac`, `audit: <id>.<action>`, `confirm: plain`). Destructive actions
(`delete`) need `confirm: typedName`.

Header: `schemaVersion: ichor.dev/plugin/v1alpha1`, `id` = the product slug `[a-z0-9-]+`,
`name` = product name, `website`, `icon`/`catalogId` only if they exist in `appcatalog.json`,
`category` from the Plan's list (default `data-services`).

## 3. Write

- Built-in: `go/plugin/builtin/<id>.yaml`. `--user`: `./<id>.plugin.yaml`.
- Order the keys as in the kube-green example; 2-space indent; comments only where they
  carry the CRD's description or a non-obvious heuristic.

### YAML quoting (expressions vs plain text)

YAML strips its own quotes before the plugin loader sees the value, so quoting decides
nothing about "text vs expression": **the key does**.

- **Expression keys** (evaluated): every `fields.*`, `when`, `enabledWhen`, `groupBy`,
  `where`, `select.*`, `aggregate.*`, a data service's or card's `health`, `cards.summary.title`
  (scalar form) and `title.count`, `row.title`, `row.subtitle`, `status.text`,
  `status.tone` (unless a tone word), `trailing.text`, item `value`/`on`/`ref`/`text`
  (relations), gauge `value`/`max`, table column `value`, `sort[]`.
  - Fixed text there needs **two** levels of quotes: `subtitle: '"Demo"'`, `title: '"Widgets"'`.
    `subtitle: "Demo"` is the expression `Demo`, an unknown name, and fails validation.
  - Single-quote any expression that contains `: ` (every `a ? b : c`) or starts with
    `[ { " ' ! & * | > % @ #`: `text: 'fields.asleep ? "Asleep" : "Awake"'`. Unquoted, YAML
    reads `: ` as a new key and the file does not parse.
- **Template keys** (text with `{{ … }}` holes): health `message`, `disabledReason`, finding
  `title`/`detail`, a text section's `text`, gauge `text`, and every string inside an action
  `body`. Plain text works as written: `message: "asleep until changed by hand"`.
- **Plain text keys** (never evaluated): `label`, `empty`, `title.one`/`title.other`, `name`,
  `reason`, `unit`, `audit`, `i18n` values. Write them as normal YAML strings.
- `tone`: a tone word (`ok`, `idle`, `info`, `warning`, `critical`, `unknown`) is taken as-is;
  anything else is an expression (`tone: health`).

`docs/plugins.md` ("Writing expressions in YAML", "Which names an expression sees") is the
normative list once CYR-278 is merged.

## 4. Self-review before running the tools

- Every `fields.*`, `dataServices.*`, action id and resource key referenced exists.
- Every health rule is triggered by at least one sample, and at least one sample is `ok`.
- Every printer column is used somewhere (or a comment says why not).
- Expressions use only §5's operators and functions (no CEL, no arbitrary code).
- Quoting (step 3): no expression key holds bare text (`subtitle: "Demo"` → `'"Demo"'`), and
  every expression with `: ` or a leading YAML indicator is single-quoted.
- Cron weekdays in samples are ascending (`"1-5"`, `"6,0"`; `"6-0"` does not parse).

## 5. Validate and lint until both pass (when the probe commands exist)

```
just probe plugin-validate <file.yaml>                       # exit 0 + JSON; else FILE:LINE: message, exit 1
just probe plugin-lint <file.yaml> --crd <crd-manifest.yaml>  # warnings: unused columns, untriggered rules, missing i18n…
just probe plugin-render <file.yaml> -demo                    # check the render tree reads well
```

Read the command's **own exit code**, never through a `| grep`/`| tail` pipe. Fix every
error; fix every lint warning or justify it in a YAML comment. Max 5 iterations, then report
what is left. Optional, with the user's OK only: `just probe plugin-render <file> -context <ctx>`
against a real cluster (read only).

For a built-in, also run `go test ./go/plugin/...` (it renders every built-in from its
samples) and `just plugin-check` if present.

Before the probe commands exist (CYR-281) but after CYR-278: a built-in is validated by
`cd go && go test ./plugin/ -run TestBuiltinsLoad` (it loads, validates and compiles every
`go/plugin/builtin/*.yaml` and fails with `file:line: path: message`). Schema-level checks
in an editor: `# yaml-language-server: $schema=../schema/plugin.schema.json` as line 1.

## 6. Migration of an existing native integration

If step 0.2 found a native reader (`go/ichorgo/kube_<x>.go`), the plugin must reach parity
with it: compare its JSON fields, health logic and demo data, and copy its semantics (not its
names) into the YAML. Deleting the native code (Go reader, Kotlin model/tab, Swift
model/view, strings, `when`/`switch` sites) is a separate PR following the kube-green
migration (CYR-280) as the pattern; do not mix it into a converter run unless asked.

## 7. Ship (built-in only)

Commit `feat: <Product> plugin (<what the cards show>)`, no Plane issue id and no competitor names
in the title, push, open a PR with the CRD source URL, the validate/lint output and a sample
render tree excerpt; merge when CI is green (the usual repo flow).

## 8. Report

The file path, the CRD source (name + version + URL), a short table of what each CRD part
became (cards, health rules, actions, findings), validator/lint results (or "draft, not
validated: plugin system not merged yet"), open heuristics the user should double-check
(health rule thresholds, which condition is "Ready"), and the PR link if any.
