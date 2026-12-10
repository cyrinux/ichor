---
name: ichor-release
description: Wait until the open Ichor PRs are merged, pull main, then tag and push a release (`just release-tag auto --yes` + atomic push) and watch release.yml. Use when the user says "release", "cut a release", "release when everything is merged", "ship it", or "/ichor-release".
---

# Ichor: merged PRs → pulled main → release

Repo `cyrinux/ichor`, the main checkout (first entry of `git worktree list`). The release itself is `just release-tag` (justfile): it refuses a dirty tree or a HEAD that is not origin/main, runs `just check`, commits the Google Play notes and makes a signed tag. Nothing is pushed for you.

## Arguments

- empty → wait for **every open non-draft PR**, then release with `auto` version
- `#262 #264` / `262 264` → wait for those PRs only
- `now` → don't wait for anything, release main as it is
- `X.Y.Z` → that version instead of `auto` (combinable: `now 1.21.0`)

## 1. Wait for the PRs

1. `gh pr list --state open --json number,title,isDraft,headRefOid,mergeable,mergeStateStatus` → the set to wait for (skip drafts unless named).
2. Per PR, each round (`UNKNOWN` merge state = not computed yet: `gh pr view N --json mergeStateStatus` again a few seconds later):
   - merged → done.
   - `mergeStateStatus` `CLEAN` and `gh pr checks N` all pass, but still open → merge it yourself (merge commit, REST, pinned sha):
     `gh api -X PUT repos/cyrinux/ichor/pulls/N/merge -f merge_method=merge -f sha=<headRefOid>`. HTTP 500 / empty body: retry every 2 min while still `clean`.
   - checks pending → keep waiting.
   - checks failing, or `CONFLICTING` / no checks reported (= conflicts with main) → don't fix it here (another job owns that branch). Tell the user and ask: wait for it, or release without it.
3. Don't poll with foreground sleep: run one background Bash until-loop (`until <all merged or one failing>; do sleep 60; done`) and wait for its exit notification. Give up after ~2 h and report what is still open.
4. Stacked PRs (`gh stack`, base branch is not `main`): merge bottom-up only, never a PR whose base PR is still open; after each one merges, the next is rebased onto main by its owner (`gh stack sync`) — wait for that rather than retargeting it yourself.
5. A PR that merges while waiting can make the others conflict: re-read `mergeable` after each merge.

## 2. Pull main

In the main checkout (not a worktree):

```sh
git status --porcelain        # must be empty; if not, stop and ask, never stash the user's work
git switch main && git fetch origin main && git merge --ff-only origin/main
```

Local `main` may track a private mirror remote, so a bare `git pull` does not bring in GitHub merges: always fast-forward to `origin/main` (what `release-tag` compares HEAD with).

Then `just next-version`: if it says nothing to release (only chore/docs/test/refactor since the last tag), stop and ask whether to release an explicit `X.Y.Z` anyway.

## 3. Tag

- Gate: if main's HEAD already has green Android and iOS runs (`gh run list --commit $(git rev-parse HEAD) --json name,conclusion`), prefix with `ICHOR_RELEASE_SKIP_GATE=1`; otherwise let the recipe run `just check` (read its exit code, not a grep/tail of its output).
- `just release-tag auto --yes` (or the given version). `--yes` = the drafted Play notes are accepted as is, the user doesn't review them.
- The tag is GPG-signed. If signing fails (no agent / pinentry in a background job), stop and ask; never fall back to `--unsigned` on your own.

## 4. Push

```sh
git push --atomic origin HEAD:main vX.Y.Z
```

Never push the tag alone. If rejected (main moved): `git tag -d vX.Y.Z && git reset --hard origin/main` only if the notes commit is the sole local commit, then `git fetch origin main && git merge --ff-only origin/main` and go back to step 3.

## 5. Watch

- `gh run list --workflow release.yml --branch vX.Y.Z` → wait for it in the background, as in step 1.
- Failure → `gh run view <id> --log-failed`, report the failing step. Don't delete or move a pushed tag without asking.

## 6. Report

Version, previous tag, PRs merged for it (number + title), release URL (`gh release view vX.Y.Z --json url`), release.yml result. Changelog text: no CYR ids, no competitor or real cluster names (the tag recipe already scrubs CYR ids).
