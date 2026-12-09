---
name: ichor-next
description: Pick the next Ichor issue from the active Plane milestone (or a given issue id) and take it to a merged PR, keeping Plane in sync. Runs on Opus by default. Use when the user says "next", "next issue", "work on issue <key>", "push the milestone", or "/ichor-next".
---

# Ichor: next issue → merged PR

Plane project **Ichor**: workspace `ichor`, project id `1bcb1238-c29f-452b-b5e7-80607673caa9`. REST only:
`PLANE_BASE_URL` and `PLANE_API_KEY` are the source of truth and must be provided in the session
environment that starts the agent; never inline or print the key. Every call:
`curl -sS -H "X-API-Key: $PLANE_API_KEY" -H "Content-Type: application/json" "$PLANE_BASE_URL/api/v1/workspaces/ichor/projects/1bcb1238-c29f-452b-b5e7-80607673caa9/<path>"`
with `<path>` = `issues/`, `issues/<id>/` (GET/PATCH), `issues/<id>/comments/`, `issues/<id>/links/`,
`states/`, `labels/`, `modules/` (milestones). States are set **by name**: `GET states/` once, map
name → id, then PATCH `{"state": "<id>"}`. Issue keys are Plane's own sequence ids.
Issues migrated from Linear carry the provenance line `From Linear CYR-nnn`.
Issues are written by `/ichor-plan` (see `.claude/skills/ichor-plan/references/issue-template.md`):
`## Context`, `## Where the code is today`, `## Scope` checklists per layer, `## Out of scope`,
`## Done when`, `## Test plan`, `## Resources`, `## Risks / gotchas`, `**Estimate:**`. The
description is the spec; this skill follows it rather than re-deriving it.

## Arguments

- empty → next issue of the **active milestone** (earliest target date with an open issue the
  loop can pick, step 1)
- `<KEY>-123` → that issue
- `I3` / milestone name → next issue of that milestone
- `status` → milestone report only, no code
- `--model <name>` → override the model for this issue only (see step 0)

## 0. Model: Opus by default

Implementation work runs on **Opus**. Sonnet drops details of these specs and Fable is
reserved for planning (`/ichor-plan`). Before step 1:

- If this session is on Opus (`/model`, or `get_session` → `claude-opus-*`), continue inline.
- Otherwise run steps 1 to 6 in one agent and only relay its report:
  ```
  Agent(subagent_type: "general-purpose", model: "opus", run_in_background: false,
        prompt: "Read <main checkout>/.claude/skills/ichor-next/SKILL.md and run it
                 with arguments: <args>. Main checkout <main checkout>.
                 Report the step-6 lines.")
  ```
- `--model fable|sonnet` from the user overrides this for the issue named in the same
  command; never pick a different model on your own, even for a hard issue (comment on the
  issue and skip it instead, step 1.5).
- `status` mode runs on any model.

## 0b. Pause check (every tick, before picking)

`/ichor-loop stop` pauses loops through a ref on origin:
```bash
git ls-remote origin refs/heads/control/pause refs/heads/control/pause-i2   # i2 = this loop's milestone, lowercased
```
If any of them exists, do not pick a new issue. An issue this loop has already claimed is
finished first (PR, merge, cleanup). Then end the loop: `CronList` → `CronDelete` the
`/ichor-next` job, or `ScheduleWakeup` with `stop: true`, and report "paused by
control/pause…". An explicit `<KEY>-123` argument from the user overrides the flag.

## 1. Pick

1. `GET modules/` → active milestone = lowest target date with progress < 100 and at least one issue pickable under step 3; a milestone with nothing pickable falls through to the next date.
2. `GET issues/?module=<id>` (fields id,name,priority,state,parent); keep status Backlog/Todo (resolve state ids by name).
3. Order: Urgent → High → Medium → Low → none, then oldest. Skip tracking issues (title starts with "Tracking:"), hand tasks (title or Context says "Hand task", or a comment says the loop skips it until a person acts; a later comment saying the person's part is done makes it pickable) and issues whose blockers are open (Plane issue relations). Sub-issues are picked like any other issue; their parent stays open until all children are Done.
4. **Read the whole context, not just the issue** (mandatory before step 2, repeat the
   relevant parts after any `/ichor-plan` rewrite):
   - `GET issues/<id>/` (+ relations) and `GET issues/<id>/comments/`: comments are
     the user's steering and override the body where they disagree.
   - **Parent chain**: while `parent` is set, GET the parent (and its comments). A
     `Tracking:` parent holds the `## Problem`, the shared `## Where the code is today`, the
     ordered `## Steps` and the feature-level `## Done when`; the child's spec assumes you know
     them (which step you are, what the previous steps built, what the next ones expect).
   - **Siblings**: `GET issues/?parent=<parent>` → for each Done sibling read its PR
     (`gh pr view N --json body,files`): its helpers, models and strings are what you build on,
     and its shape is the pattern to copy. For each open sibling note what it owns so you do not
     implement it by accident.
   - **Relations**: every blocking issue must be Done (else skip, step 1.3); read related issues
     and `blocks` issues' titles and bodies for scope boundaries.
   - **Resources**: open every link in `## Resources` that points into the repo, every
     Plan page it cites (a Plane page titled `Plan: …`), and the milestone description
     (`GET modules/<id>/`): the theme says what "good" looks like for this iteration.
   Write a 5–10 line "what I understood" summary in your working notes (step, inputs from
   siblings, boundaries, acceptance); if it conflicts with the issue body, a comment (`POST issues/<id>/comments/`) the
   conflict and follow the parent + comments.
5. **Vague issue** (any of `## Context`, `## Scope`, `## Done when`, `**Estimate:**` missing, or a one-line body): do not guess and do not block the loop. Run `Skill("ichor-plan", args: "<issue id>")` (it rewrites the spec on Fable), re-read the issue, and continue. If it is still vague, or the estimate is `L`, comment what is missing (`POST issues/<id>/comments/`) and skip to the next issue of the pick order; an explicit `<KEY>-123` from the user is the exception: write a short scope as a comment and ask.

## 2. Start

Several `/ichor-next` loops may run at once, all as the same user: Plane state and assignee
cannot tell them apart, so claim the issue with a git ref only one pusher can create.

1. **Claim** (from the main checkout, before touching Plane):
   ```bash
   git fetch -q origin
   c=$(git commit-tree "origin/main^{tree}" -p origin/main -m "claim <key>-123 $(date +%s%N)")
   git push --force-with-lease=refs/heads/claim/<key>-123: origin "${c}:refs/heads/claim/<key>-123"
   ```
   The empty lease means "only if it does not exist yet": exactly one loop succeeds. The commit
   must be unique per claimer: pushing `origin/main` itself makes a second claim a silent
   "Everything up-to-date" success. Keep the braces in `"${c}:refs/…"` (zsh reads `$c:r` as a
   modifier).
   - Rejected (`stale info` / `rejected`) → another loop owns it: skip to the next issue of the
     pick order, change nothing in Plane, open nothing.
   - A claim branch older than 6 hours whose issue is still Backlog/In Progress with no PR is
     stale (a dead loop): delete it (`git push origin --delete claim/<key>-123`) and claim again.
2. Re-read the issue (`GET issues/<id>/`): if it is no longer Backlog/Todo, or already has a PR link,
   release the claim (`git push origin --delete claim/<key>-123`) and skip it.
3. Claim in Plane: assign the issue to yourself (`PATCH issues/<id>/` with `assignees`), then PATCH `state` to the id of "In Progress".
4. EnterWorktree named after the issue key (`<key>-123-short-slug`).

Work that is not a Plane issue (e.g. fixing a red main) claims `claim/fix-<short-slug>` the
same way, after checking `gh pr list --state open` for a PR already fixing it.

Running more than one loop: give each its own milestone (`/ichor-next I2`, `/ichor-next I3`),
so they rarely meet even before the claim.

## 3. Build (follow the spec)

1. **Orient from the spec, not from scratch**: open every path in `## Where the code is today`
   (a path that no longer matches is worth a a comment (`POST issues/<id>/comments/`), then grep for where it moved).
   Read the "Pattern to copy" PR first: `gh pr view N --json files,body` and the 3–6 files it
   names; copy its shape (helper, demo data, test, repository call, view, strings).
2. Work the `## Scope` checklists in order: Go first (table tests before code, run them, read
   the exit code), then Android, then iOS. Each box is a deliverable; nothing in
   `## Out of scope` is started, even if it looks like a one-liner.
3. `## Risks / gotchas` and the repo rules apply (no real cluster or company names, strings on
   both platforms with matching placeholders, iOS views compile only on macOS CI, Go tests via
   the repo scripts, `./build.sh check` exit code is the verdict, `just i18n-check`,
   `just a11y-check`).
4. Before opening the PR, walk `## Done when` line by line and `## Test plan`; anything you
   cannot verify (a macOS-only view, a real-cluster path) is stated as unverified in the PR body.
5. Keep the issue in sync: `PATCH issues/<id>/` ticks the Scope boxes (`- [ ]` → `- [x]`) as each
   layer lands; a decision that departs from the spec is a a comment (`POST issues/<id>/comments/`) before the PR, not a
   surprise in review.
6. Found work the spec did not foresee: do not widen the PR. Create a follow-up issue in the
   same milestone with the template headings (Context, Scope, Done when, Estimate S/M), label
   it, link it with related issues, and mention it in step 6.

## 4. Ship

- Commit `feat|fix|refactor: …` — no CYR id in the commit/PR **title** (changelog source); put `Closes <KEY>-123` in the PR body so the issue can be traced. PR body: summary, the `## Done when` list as the test plan with what was verified and how, what is unverified, follow-up issue ids.
- One issue = one PR by default. If the diff is too big to review as one, or splits into
  layers that each build on the previous (Go core → Android → iOS, a refactor then the feature),
  ship a **GitHub stack** with `gh stack` instead of one large PR:
  `gh stack init` on the worktree branch, commit the first layer, `gh stack add <branch>-2` for
  the next layer, and so on; then `gh stack submit --auto --open` pushes every branch and opens
  the chained PRs. Each PR must build and pass checks on its own. `Closes <KEY>-123` goes only
  in the top PR's body; the others say `Part of <KEY>-123`. Link every PR on the issue. Merge
  bottom-up (merge commit, as below), and `gh stack sync` after each merge so the next PR
  rebases onto main. `gh stack view` shows the state; `gh stack --help` for the rest.
- Before `gh pr create`, check no other PR closes the issue:
  `gh pr list --state open --search "<KEY>-123 in:body"`. If one exists, do not open a second one:
  compare, and either close yours with a "duplicate of #N" comment or leave a review on theirs.
- Push, `gh pr create`; then immediately:
  - `POST issues/<id>/links/` {url: PR, title: "PR #N"}, then PATCH `state` to "In Review"
  - a comment (`POST issues/<id>/comments/`) on the issue with the PR link and a 2-line summary.
- Watch `gh pr checks`; fix failures. A check that fails on your own change is yours to fix. A
  mechanical failure you cannot reproduce where you run (the agent pod has no Go/Java toolchain —
  e.g. `gofmt needed: <file>`): post the failed file and the suspected formatting on the PR as a
  comment (one comment, no speculation loops), do not hand-guess whitespace edits without a
  formatter, and leave the branch to the loop's next tick.
  Merge with a merge commit when green (REST via `gh api` if `gh pr merge` lacks scope).
- After merge: PATCH `state` to "Done", comment with what shipped and any follow-up issue created. If the issue has a parent (`parent`) and every sibling is Done, set the parent to Done too with a comment listing the children's PRs. If the "Plan: Roadmap" Plane page has a row for this feature, update its status there.

## 5. Clean up (mandatory once the PR is merged)

Never leave the worktree or its local branch behind. From the main checkout (first entry of `git worktree list`):

1. ExitWorktree with `action: "remove"` (or `git worktree remove --force .claude/worktrees/<name>` if the session is no longer inside it).
2. `git worktree prune`
3. `git branch -D <branch>` (every branch of the stack, if you shipped one) — the branch is merged, so a force delete is safe; `git fetch --prune origin` to drop the remote-tracking ref too (GitHub deletes the remote branch on merge, otherwise `git push origin --delete <branch>`).
4. Release the claim: `git push origin --delete claim/<key>-123` (also when the issue is dropped
   or closed without a PR).
5. `git checkout main && git pull --ff-only`
6. Verify: `git worktree list` shows only the main checkout, `git branch --list '<branch>'` prints nothing, and `git ls-remote origin refs/heads/claim/<key>-123` prints nothing. Report them in the final message.

If the PR is **not** merged (CI red, waiting on review), keep the worktree and branch and say so explicitly in the report.

## 6. Report

One line per issue: key, title, PR URL, state, model used, and "worktree + branch removed" (or why not). Then the milestone's progress (`GET modules/<id>/`), issues skipped as vague (with what `/ichor-plan` did), follow-ups created, and the next issue in line.

## `status` mode

For each milestone: target date, % done, open count by priority, days left, and "at risk" if open issues > what fits before the target date (assume ~1–2 issues/day). Suggest which Low issues to move out to keep the date, and list issues that would fail the step-1.5 vagueness check (candidates for `/ichor-plan`).
