---
name: ichor-fix
description: Repair what the issue pipeline does not own - a red main, a failing or flaky CI run, or a dependency bump Dependabot leaves to a human - and take it to a merged fix. Use when the user says "fix main", "CI is red", "the build is broken", "fix the flaky test", "the deps are behind", "merge dependabot", "/ichor-fix", or "/ichor-fix #1234".
---

# Ichor: red main / CI / dependency bumps → merged fix

Repo `cyrinux/ichor`, the main checkout (first entry of `git worktree list`). This is the counterpart of
`/ichor-next`: `/ichor-next` only moves Plane issues forward, so nothing owns a `main` that
went red, a check that fails or flakes, or a Dependabot bump that needs `go mod tidy`
(`.github/dependabot.yml` says such a bump "fails the check and is finished by hand").

The fix itself is often not a Plane issue. When the failing run points at one (an issue link
in the log, a `Closes <key>-…` in the change), follow `/ichor-next` for that issue instead of
this skill; otherwise work the fix as a non-issue change.

## Arguments

- empty → the newest failing run of `main`
- `<run-id>` / `<run URL>` → that run
- `#123` / `123` → that pull request (a Dependabot or flake-update one)
- `deps` → every open dependency PR (Dependabot + `flake-update`), merged one by one
- `flake` → the `flake.lock` PR only
- `--model <name>` → override the model for this fix only

## 0. Before touching anything

1. `gh pr list --state open` → a PR already fixing this? If yes, don't open a second one; help
   that one instead.
2. Claim a git ref only one fixer can create, so two loops don't collide (from the main
   checkout; a fix has no Plane issue, so the issue key is a short slug):
   ```bash
   git fetch -q origin
   c=$(git commit-tree "origin/main^{tree}" -p origin/main -m "claim fix-<slug> $(date +%s%N)")
   git push --force-with-lease=refs/heads/claim/fix-<slug>: origin "${c}:refs/heads/claim/fix-<slug>"
   ```
   Rejected → someone else owns it; stop and say so. A ref older than 6 hours with no PR is
   stale: delete it and claim again.
3. `EnterWorktree` named `fix-<short-slug>`.

## 1. Find and read the failure

1. `gh run list --branch main --limit 30 --json databaseId,name,conclusion,headSha,createdAt,event`
   → the newest run whose conclusion is `failure`. A failure whose `headSha` is already followed
   by a green run of the same workflow is superseded: skip it (say so).
2. `gh run view <id> --json jobs,url` then `gh run view <id> --log-failed` → the failing job and
   step. Note that a re-run of a green commit can also be the culprit.
3. **Classify before you code**: a real failure (a test, a build, a check) versus infra/flake
   (a runner killed, a step with no output recorded, a network/registry error). The repo has a
   history of the second shape - an Android "Release APKs" job that failed with no failing step
   recorded, and Plumber exiting with a runtime error. For an infra/flake, find the cause or the
   owner of the flake; **do not** just re-run until green and call it fixed.

## 2. Reproduce, then fix

1. Work under the repo's dev shell (`nix develop`); the agent pod has no toolchain - if there is
   no dev shell here, say so rather than reasoning the fix works.
2. `./build.sh check` is the single verdict (gofmt, vet, staticcheck, dead code, the Go tests
   under `-race`, govulncheck, Kotlin unit tests, Android Lint). Individual gates:
   `just test-race`, `just vuln`, `just deadcode`, `just length-check`, `just i18n-check`.
   Read the **exit code**, never a grep or a tail of the log.
3. Fix with one change, and add a regression test when the failure had none. A flaky test: fix
   the test or the timing/ordering that makes it flake. The repo retries the iOS smoke once on a
   busy runner on purpose - that is not a licence to retry everything.
4. The repo's rules still apply (CONTRIBUTING.md): no `panic(`, no file over 800 lines, sign-off
   on every commit, no real cluster or company names.

## 3. Dependency PRs (`#123`, `deps`, `flake`)

For each target PR, `gh pr view N --json title,mergeStateStatus,headRefOid,files`:

- A bump that needs `go mod tidy`: run it, commit the tidy, push to the PR branch (a maintainer
  may push to a Dependabot branch).
- A `flake-update` PR is opened with the workflow token, and **a PR opened with that token starts
  no workflow**: close and reopen it so the Android, iOS and dev-shell checks run
  (`.github/workflows/flake-update.yml`). A flake bump also invalidates the Nix store cache, so
  the first Android run after it is slow - that is expected.
- Merge only with Android **and** iOS green, with the pinned sha:
  `gh api -X PUT repos/cyrinux/ichor/pulls/N/merge -f merge_method=merge -f sha=<headRefOid>`
  (HTTP 500 / empty body: retry every 2 min while still `clean`).
- Never merge a bump that a `just check` / CI says breaks a shell or a platform; report it and
  leave it for the owner.

## 4. Ship

- Commit `fix: …` (no CYR id in the title; it is changelog source), signed off (`-s`), author
  matching the sign-off.
- PR body: what failed, the run URL, the root cause, the fix, and the run/check that proves it.
  A fix without an issue gets no `Closes` line; a fix for a Plane issue follows `/ichor-next`
  and puts `Closes <KEY>-123` in the body.
- Delete the `claim/fix-<slug>` ref once the PR is open.

## 5. Report

The run/PR URL, the root cause, the fix, and the CI verdict. If you could not reproduce or the
cause is still unknown (e.g. the Plumber runtime error), say exactly that - do not mark it fixed.
