---
name: ichor-prep
description: Pre-work for `/ichor-plan` on a cheap model - capture raw ideas and bugs into the Plane inbox, take a backlog/repo snapshot (shipped-but-open, duplicates, stale specs, roadmap drift), fold the user's issue comments into the bodies, and gather a research digest (upstream releases, CI failures, PR follow-ups) into a dated "Pre-plan" Plane page that `/ichor-plan` reads first. Use when the user says "idea:", "note this bug", "add to the inbox", "prep the planning", "groom the backlog", "what changed upstream", or "/ichor-prep".
---

# Ichor: pre-work for `/ichor-plan`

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
Repo `cyrinux/ichor`, the main checkout (first entry of `git worktree list`).

`/ichor-plan` (Fable) is the architect: it decides milestones, priorities, splits and writes
full specs. This skill does the cheap, mechanical part before it, so Fable spends its run on
judgement instead of grepping: it **collects and verifies facts, it does not plan**. Never set
priorities above what the rubric below allows, never move issues between milestones, never
write `## Scope` / `## Done when` / `**Estimate:**` (those headings tell `/ichor-next` an issue
is ready; writing them here would let the loop grab a half-thought issue).

## Arguments

- `idea "text"` / `bug "text"` → capture one item into the inbox (step 2), nothing else
- `snapshot` → backlog and repo hygiene (step 3)
- `groom` → fold the user's comments into issue bodies (step 4)
- `digest` → research digest (step 5)
- empty → `snapshot` + `groom` + `digest`, one Pre-plan document (step 6)
- `--dry-run` (combinable) → print everything, write nothing to Plane

## 0. Run on Sonnet

Capture (`idea`/`bug`) runs inline on any model: it is a few calls. For the other modes, if this
session is on Opus or Fable, delegate to one agent so the expensive models are kept for planning
and implementation:

```
Agent(subagent_type: "general-purpose", model: "sonnet", run_in_background: false,
      prompt: "Read <main checkout>/.claude/skills/ichor-prep/SKILL.md, then run it with
               arguments: <args>. Work from <main checkout>. Report step 7.")
```

The calling session only relays the report.

## 1. Ground rules (every mode)

- **The inbox is "no milestone"**. `/ichor-next` only picks issues of a milestone, so an issue
  without one is invisible to the loop until `/ichor-plan` triages it. Never give a captured
  issue a milestone.
- **Hands off running work**: issues In Progress / In Review belong to a loop; comment only.
- **Reuse the taxonomy**: `GET labels/` once per run. Kind = exactly one of
  `Bug` / `Feature` / `Improvement`; area = existing `area:*` labels. Never create a label or a
  milestone (module) here; propose it in the report.
- **No real names**: no user cluster, company, account or node names in issue text (invent
  samples); no competitor names; no issue ids in titles.
- **Verify before you write a fact**: a path is cited only after `ls`/`grep` in this run; "shipped"
  only with a merged PR number.
- States of the project: Backlog, Todo, In Progress, In Review, Done, Canceled, Duplicate.
  There is no Triage state; new issues go to **Backlog**.

## 2. Capture (`idea` / `bug`)

1. Duplicate check: `GET issues/?search=<2-3 key words>`
   (and once more with a synonym), plus `gh pr list --state all --search "<key words>" --limit 5`.
   - Match found → comment on it (`POST issues/<id>/comments/`) with the user's text ("From /ichor-prep: …") and stop;
     report the id.
2. Quick grounding (≤ 5 minutes): `grep -rn` the 1–3 symbols or screens the idea touches in
   `go/ichorgo`, `app/src/main/java/name/levis/ichor`, `ios/`. Note what exists today.
3. `POST issues/` in **one** call: no module (milestone), `state` = id of Backlog (by name),
   title imperative ≤ 80 chars, labels = one kind + 1–3 areas, priority: `Bug` that breaks a
   shipped feature → `high`, everything else → `none` (`/ichor-plan` sets it). Body:

   ```markdown
   ## Raw idea

   <the user's words, verbatim>

   ## Notes from /ichor-prep (<YYYY-MM-DD>)

   * Touches: `<path>:<line>` `<Symbol>` — <what it does today> (verified)
   * Related: <key>-nn "<title>" (<why>), PR #nn
   * Open questions for /ichor-plan: <what a spec writer must decide>
   ```

4. Report: id, URL, labels, and "in the inbox; `/ichor-plan` will triage it".

## 3. Snapshot

Read once: `GET issues/?per_page=250` by state (Backlog, Todo, In Progress, In Review; one GET per state name), `GET modules/`, `git -C <main checkout> fetch -q && git log origin/main --oneline -60`,
`gh pr list --state merged --limit 60 --json number,title,mergedAt,body`.

For every open issue (Backlog/Todo), check and record:

| Check | How | Action |
|---|---|---|
| Already shipped | merged PR whose title/branch/body has the issue id (or `From Linear CYR-xxx` for migrated ones), or whose title matches | id in PR title or branch → comment with the PR link + PATCH state to Done. Title match only → list it, do not close |
| Duplicate | same intent as another open issue (titles + first Context line) | exact same title → PATCH state to Duplicate with a comment naming the original; otherwise list the pair |
| Stale spec | every `` `path` `` and `` `Symbol` `` in `## Where the code is today` | `ls` / `grep -n`; list missing or moved ones with the new location |
| Not ready | missing any of `## Context`, `## Scope`, `## Done when`, `**Estimate:**`, or estimate `L` on a leaf | list (these are `/ichor-plan` rewrite candidates) |
| Blocked wrongly | `GET issues/<id>/` and its relations: blocker Done/Canceled, or blocker in a later milestone | list |
| Label gaps | no kind label, or no `area:*` | add the obvious ones (PATCH `labels`), list the rest |
| Inbox | no milestone | list with age |

Also, per milestone: open count by priority, days to target, fits at 1–2 issues/day or not.
Roadmap drift: in the Plane page "Plan: Roadmap: DevOps, sysadmin and UX features"
(workspace pages), rows marked open
whose feature has a merged PR → list them (do not edit the document; `/ichor-plan` does).

## 4. Groom

Since the last Pre-plan document's `createdAt` (or the last 14 days if none):
`GET issues/<id>/comments/` on every open issue updated in that window (`updatedAt` from step 3's list).
Keep comments **by the user** (not by agents: skip bodies starting with "From /ichor-",
"Spec rewritten by", "Claimed by", PR links posted by `/ichor-next`).

For each issue with user steering:
- Backlog/Todo → PATCH `description_html`/`description` appending, below `## Context` (or at the end if
  there is no Context), a section `## Steering (from comments, <YYYY-MM-DD>)` with each point
  quoted and dated. Do not otherwise change the body. If the comment contradicts the spec
  ("drop the iOS part", "use X instead"), add the issue to the "needs re-plan" list.
- In Progress / In Review → do nothing but list it (the running loop reads comments).

## 5. Digest

Demand signals, each with a source link, newest first. Skip a source that has nothing new.

1. **Upstream releases** since the last Pre-plan (or 30 days):
   `gh release list -R <repo> --limit 5` for `siderolabs/talos`, `siderolabs/omni`,
   `kubernetes/kubernetes`, `argoproj/argo-cd`, `fluxcd/flux2`, `cert-manager/cert-manager`,
   `prometheus-operator/prometheus-operator`, and the repos of direct deps in `go/go.mod`.
   For each new minor/major: compare with the version in `go/go.mod` (machinery, cosi
   runtime, grpc), skim the notes for new APIs/resources/deprecations Ichor reads
   (`grep -rn "<kind or rpc>" go/ichorgo`), one line each: "what changed → what Ichor could do
   or must fix".
2. **CI**: `gh run list --branch main --limit 30 --json conclusion,name,url,createdAt` → red or
   flaky workflows on main (red runs whose failure is infra, not code, are noted as such).
3. **Follow-ups in merged PR bodies** (step 3's list): lines with "follow-up", "later",
   "TODO", "not in this PR", "out of scope" → each with PR number, and the issue id if an issue
   already covers it.
4. **Code TODOs added recently**: `git log origin/main --since=<window> -p | grep -E "^\+.*(TODO|FIXME)"`.
5. **App catalog / CRD gaps**: apps in `go/ichorgo/appcatalog.json` without a reader, if the
   Study document lists them as gaps (do not re-derive the study).

A digest item never becomes an issue here, except a red main CI run with a clear cause:
capture it as a `Bug` via step 2 with priority 2 High.

## 6. Write the Pre-plan document (empty arguments or several modes)

Create a Plane page titled `Pre-plan: <YYYY-MM-DD>` (`POST` workspace `pages/`) with:

```markdown
# Pre-plan <YYYY-MM-DD>

Written by /ichor-prep for /ichor-plan. Facts verified on origin/main @ <short sha>.
Window: since <previous Pre-plan date or "last 30 days">.

## Actions already taken
* Closed as shipped: <key>-nn (PR #nn) …
* Duplicates marked: …  · Labels added: …  · Steering folded: <key>-nn …  · Inbox items captured: …

## Waiting on a human
| Hand task | Milestone | What the person must do |

Hand tasks do not go in "Needs re-plan": the spec is fine, the loop just cannot do them.

## For /ichor-plan to decide
### Inbox (no milestone)
| Issue | Kind | Areas | Age | One-line ask |
### Needs re-plan (steering contradicts spec, stale paths, not ready, L leaves)
| Issue | Milestone | Why |
### Possible duplicates / possibly shipped (title match only)
### Wrong blockers
### Roadmap rows to update
### Milestone load
| Milestone | Target | Open (U/H/M/L) | Days left | Fits? |

## Digest
### Upstream
### CI on main
### Follow-ups from merged PRs
### New TODOs
```

Keep the section headings even when a section is empty ("none"): `/ichor-plan` reads them by name.
One document per day: if "Pre-plan: <today>" exists, update it.

## 7. Report

Short: the page URL (or the captured issue id), counts per section, actions taken in Plane
(each with id), and the three items `/ichor-plan` should look at first. Then suggest
`/ichor-plan` (empty args) as the next step.
