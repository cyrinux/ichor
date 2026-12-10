---
name: ichor-plan
description: Plan the next set of Ichor tasks and sub-tasks in Plane (project Ichor) as a software architect on the Fable model - audit the existing labels and milestones, triage, prioritise, and write implementation-ready specs with file paths, acceptance criteria and resource links so that a weaker agent (`/ichor-next`) can implement them. Use when the user says "plan the next tasks", "fill the backlog", "break down issue <key>", "triage this idea", "refine the milestone", or "/ichor-plan".
---

# Ichor: next tasks and sub-tasks, written for a weaker implementer

Plane project **Ichor**: workspace `ichor`, project id `1bcb1238-c29f-452b-b5e7-80607673caa9`. REST only:
`PLANE_BASE_URL` and `PLANE_API_KEY` are the source of truth and must be provided in the session
environment that starts the agent; never inline or print the key. Every call:
`curl -sS -H "X-API-Key: $PLANE_API_KEY" -H "Content-Type: application/json" "$PLANE_BASE_URL/api/v1/workspaces/ichor/projects/1bcb1238-c29f-452b-b5e7-80607673caa9/<path>"`
with `<path>` = `issues/`, `issues/<id>/` (GET/PATCH), `issues/<id>/comments/`, `issues/<id>/links/`,
`states/`, `labels/`, `modules/` (milestones). States are set **by name**: `GET states/` once, map
name → id, then PATCH `{"state": "<id>"}`. Issue keys are Plane's own sequence ids.
Issues migrated from Linear carry the provenance line `From Linear CYR-xxx`.
**Pages are workspace-level**: `GET`/`POST $PLANE_BASE_URL/api/v1/workspaces/ichor/pages/`
(POST takes `name` + `description_html`). The project-level `projects/<id>/pages/` always
returns an empty list: never conclude from it that a page does not exist.
Repo `cyrinux/ichor`, the main checkout (first entry of `git worktree list`). The consumer of every issue
this skill writes is `/ichor-next`: a loop that picks the highest-priority Backlog/Todo issue of
the active milestone and takes it to a merged PR. It skips titles starting with `Tracking:`,
skips issues whose blockers are open, and stops to ask when an issue is vague. So the output of
this skill is judged by one question: **can an agent that has never seen the repo ship this
issue in one PR from the description alone?**

## Arguments

- empty → refine the **active milestone** (lowest target date with progress < 100 **and at
  least one open leaf the loop can pick**) and pre-plan the **next** one. Tracking parents and
  hand tasks (title or Context says "Hand task", or a comment says the loop skips it until a
  person acts) are not pickable: a milestone with only those falls through to the next one,
  and they are listed under "Waiting on a human" in the report (step 6)
- `I4` / milestone name → plan that milestone only
- `<KEY>-44` → break that issue into sub-issues (and rewrite its body as the tracking parent)
- `"free text"` → triage an idea or bug report into one or more issues
- `--dry-run` (combinable) → print the full plan, write nothing to Plane

## 0. Run on Fable

The analysis and drafting must run on the Fable model. If this session is not already on
Fable (`/model` or `get_session` says `claude-fable-*`), delegate steps 1 to 5 to one agent:

```
Agent(subagent_type: "general-purpose", model: "fable", run_in_background: false,
      prompt: "Read <main checkout>/.claude/skills/ichor-plan/SKILL.md and its
               references/, then run it with arguments: <args>. Work from
               <main checkout>. Report the final table.")
```

The agent has the Plane REST credentials in its environment and the repo; it writes to Plane itself (step 5). The calling
session only relays the report (step 6). Never split the plan across models: one planner, one
pass, so priorities are consistent.

## 1. Read the taxonomy before inventing one

Every run starts by reading, never assuming, the live categories:

0. The newest Plane page titled `Pre-plan: <date>` (workspace pages, newest first), written by `/ichor-prep`.
   If it is ≤ 7 days old, use it as the starting point: its "Actions already taken" are done
   (do not redo them), its "For /ichor-plan to decide" sections are your work list, and its
   Digest replaces your own gap hunt in step 2 (still re-verify any path you cite). Older or
   absent → proceed without it and suggest `/ichor-prep` in the report.
1. `GET` the project (`$PLANE_BASE_URL/api/v1/workspaces/ichor/projects/1bcb1238-c29f-452b-b5e7-80607673caa9/`) → the "How this project is organised" section is the contract.
2. `GET labels/`. As of 2026-10-09 there are two families:
   - **kind** (exactly one per issue): `Bug`, `Feature`, `Improvement`
   - **area** (one or more): layers `area:go-core`, `area:android`, `area:ios`; domains
     `area:kubernetes`, `area:talos`, `area:crd`, `area:gitops`, `area:ux`, `area:security`,
     `area:large-clusters`, `area:tech-debt`, `area:ci`
3. `GET modules/` (milestones): `I1`…`I7` are themed iterations (foundations → generic CRD depth
   → observability → Talos ops → ecosystem CRDs → GitOps depth → UX & reach) plus feature
   milestones such as `GKE · Google user sign-in`. Each milestone's description states its theme.
4. `GET issues/?per_page=250` (id, name, priority, state, module, labels, parent, description)
   → the whole backlog. Build a map title → id; it is the duplicate check for every new issue.
5. List the workspace pages → read "Study: axes of improvement" (the rationale for
   I1–I7, the open-items list and the CRD coverage gaps). It is the demand signal; the repo has
   no GitHub issues.
6. Repo truth, from the checkout (the study is a snapshot; the code moves daily):
   - Plane pages titled `Plan: …`: the roadmap tables (D/S/U/K rows with status) and the per-feature
     plans → what a row says is still open
   - `git log --oneline -40` and `gh pr list --state all --limit 30` → what shipped this week
   - `ls go/ichorgo | grep -c kube_`, `grep -n "^func [A-Z]" go/ichorgo/<topic>*.go` → the
     exported surface that exists today
   - "Integration requests" data: `go/ichorgo/appcatalog.json` and `grep -rn "api group"`.

### Creating a category is the exception

- **New label** only when ≥ 3 issues in this plan would carry it and no existing label fits
  (example of a fit you must reuse: Omni work is `area:talos`; Prometheus/Alertmanager is
  `area:crd`; README/site text is `area:tech-debt` or rides on the feature). Keep the
  `area:<slug>` form, add a one-line description, pick a colour unlike its neighbours.
  `POST labels/`.
- **New milestone** only when ≥ 4 issues share a theme that fits none of the existing ones.
  Name `I<n> · <Theme>` (or `<Product> · <Theme>` for a feature milestone), a description
  with the theme and a "done when", target date after the last existing one, `POST modules/`.
- Never rename or retire existing labels/milestones in this skill; propose it in the report.

## 2. Decide what the plan covers

For the chosen scope, classify every existing open issue (Backlog/Todo, not In Progress/
In Review, those belong to a running loop):

| State of the issue | Action |
|---|---|
| Has `## Context`, `## Scope` per layer, `## Done when`, `**Estimate:**`, and a resources list | leave it; fix labels/priority only |
| One-liner or missing any of the above | **rewrite** the body with the template (keep the user's words as the first line of Context) |
| Estimate L, or scope lists > 3 independent deliverables | **split** into sub-issues ≤ M each; parent becomes `Tracking: …` |
| Hand task, not done yet | leave it; list it in the report under "Waiting on a human" |
| Duplicate of another issue | PATCH state to Duplicate with a comment naming the original |
| Shipped already (check the code, the row in the "Plan: Roadmap" Plane page, merged PRs) | comment with the PR link, state Done |
| Comments from the user on the issue | they are steering: fold them into the body |

**Inbox**: open issues with no milestone (captured by `/ichor-prep idea|bug`, body starts
with `## Raw idea`) are invisible to `/ichor-next`. Triage each one in every run: give it a
milestone and a full spec (rewrite with the template, keeping `## Raw idea` as the first lines
of Context), merge it into an existing issue (`duplicateOf`), or cancel it with a comment.

Then find what is **missing** for the milestone's theme, from the sources in step 1.6:
roadmap rows still partial, study §3/§4 open items, follow-ups mentioned in merged PR bodies
("follow-up:", "later:"), unused APIs the study lists, bugs visible in recent CI runs
(`gh run list --limit 20`). Add them as new issues. Do not pad: a milestone should be
finishable by ~1–2 issues/day before its target date; what does not fit goes to the next
milestone with a note in the report.

## 3. Priority and order

Set `priority` on every issue, with this rubric (the loop picks Urgent first, then by age):

| Priority | Use for |
|---|---|
| 1 Urgent | red CI/main, data loss or security exposure, release blocker, the one item that defines the milestone |
| 2 High | unblocks other issues (blocker of ≥ 2), roadmap row the milestone description names, parity gap users hit |
| 3 Medium | default for planned feature work |
| 4 Low | polish, leftovers, nice-to-have readers, anything that can slip a milestone |

Rules:
- At most two Urgent per milestone; if three deserve it, the milestone is overloaded: move work.
- Dependencies are **relations**, not prose: `blockedBy` on the dependent issue. The loop skips
  blocked issues, so a wrong relation silently stalls the milestone; only add one when the
  dependent PR cannot compile or be tested without the other merged.
- Do not split an issue only to keep PRs small: `/ichor-next` can ship one issue as a GitHub
  stack (`gh stack`, chained PRs per layer). Split when the parts are separately useful or
  schedulable, and say in `## Risks / gotchas` when a stacked PR is the expected shape.
- Sub-issues inherit the parent's milestone; their priority orders them (first step = highest).
- Prefer small Go-first issues early in a milestone: Go core is the cheapest layer, UI parity
  on both platforms dominates the cost (study §5).

## 4. Write each issue with `references/issue-template.md`

Fill every section; "n/a" is acceptable, an absent section is not. What makes the spec usable
by a weaker agent:

- **Where the code is today**: real paths and symbols, verified with `grep` in this run
  (`go/ichorgo/kube_client.go:537 kubeReadJSON`, `app/src/main/java/name/levis/ichor/data/…`,
  `ios/IchorCore/Sources/IchorCore/…`, `ios/Ichor/Views/…`). A wrong path costs the
  implementer an hour; an unverified one is not allowed.
- **A pattern to copy**: one merged PR that did the same shape of work (reader, mutation,
  long-running `Start*`/`*Run` operation, new screen, settings toggle, background alert) with
  its number and 3–6 of its files. `gh pr list --state merged --search "<keyword>"` then
  `gh pr view N --json files`.
- **Scope per layer**, each a checklist: Go (exported funcs with signatures, demo data,
  `kubeReadJSON`/`kubeMutate`/`nodeAction` helper, audit log entry for mutations, can-I gate,
  table test with `httptest`, `just probe` subcommand); Android (repository call, model,
  screen/route, strings in `app/src/main/res/values/strings.xml`); iOS (`TalosClient.swift`
  call, IchorCore model, view, `ios/Ichor/Localizable.xcstrings` entries; views compile only
  on macOS CI). README/fastlane line if user-visible.
- **Done when**: observable behaviour, both platforms, one line each, checkable without the
  author.
- **Out of scope**: what the implementer must not start, with the follow-up issue id if one
  exists.
- **Resources**: upstream API/docs URLs from `references/links.md` (add new ones there when
  you cite them), the Plane `Plan: …` page (its URL), the study section, related issues.
- **Risks / gotchas**: the platform caveats the implementer will hit (gomobile only passes
  strings/ints/bytes, no real cluster or company names in code or tests, strings on both
  platforms with matching placeholders, `./build.sh check` exit code is the verdict, Pod
  Security Admission refusals, Talos role needed: os:reader/operator/admin).
- Estimate line: `**Estimate:** S|M|L · **Layers:** go, android, ios`. L is not allowed on a
  leaf issue: split it.
- Titles: imperative, ≤ 80 chars, no CYR id, no competitor names, safe to reuse as a PR title
  and changelog line. Keep the roadmap code in parentheses when there is one (`(S2)`, `(U1)`).
- Labels: one kind + the layers touched + one or two domains. Sub-issues get the same.

## 5. Write to Plane (skip with `--dry-run`)

1. Duplicate check again, right before each create: `GET issues/?search=<3 key words>`
   and `gh pr list --state open --search "<key words>"` (a loop may have started it).
2. Create every issue in **one** `POST issues/` call: `name`, full `description`, `labels`,
   `priority`, `state` = id of Backlog (by name), `parent` for sub-issues, then add the module
   (`POST modules/<id>/module-issues/`) and the blocked-by/related relations where decided. Never create a title
   first and fill the body later: a running loop could claim the half-written issue.
3. Rewrites of existing issues: `PATCH issues/<id>/` with the full new description, then comment (`POST issues/<id>/comments/`) "Spec rewritten by /ichor-plan on <date>:
   <what changed>". Do not edit issues in In Progress / In Review; comment instead.
4. Splits: create the children with `parent`, then rewrite the parent as `Tracking: …`
   with the ordered list of children and the "done when" of the whole, priority = highest child.
5. Record the plan: comment on the milestone's tracking issue (or the module description) with the run summary (added / rewritten
   / split / moved, each with ids and one line). Module ids come from `GET modules/`.
6. If the roadmap table in the "Plan: Roadmap" Plane page is now wrong (a row's
   status), fix the row in the same run and note it in the report.

## 6. Report

A table, one row per issue touched: id, title, milestone, priority, estimate, action
(added / rewritten / split into N / moved / closed), blockers. Then: the milestone's open
count by priority and whether it still fits its target date at 1–2 issues/day; any label or
milestone created; any proposals you did not act on (renames, retirements, items moved out);
"Waiting on a human": every open hand task, one line each, with what the person must do.
Finish with the first three issues `/ichor-next` will now pick, in order.
