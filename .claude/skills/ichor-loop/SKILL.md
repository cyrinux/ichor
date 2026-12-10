---
name: ichor-loop
description: Start, stop or check the recurring `/ichor-next` loop(s). Use when the user says "start the loop", "stop the loop", "pause ichor-next", "resume the loop", "is the loop running", or "/ichor-loop start|stop|status".
---

# Ichor: start / stop the `/ichor-next` loop

Several `/ichor-next` loops may run at once, in different sessions or machines, so stopping
one session's timer is not enough. The switch is a git ref on origin that every loop checks
before picking an issue (step 0 of `ichor-next`):

| Ref                                    | Effect                              |
|----------------------------------------|-------------------------------------|
| `refs/heads/control/pause`             | every loop stops picking new issues |
| `refs/heads/control/pause-<milestone>` | only loops on that milestone (`i2`) |

Stopping is graceful: a loop that is mid-issue finishes it (PR, merge, cleanup), then sees
the flag at its next tick and ends itself. It never abandons a claimed issue half done.

Run git from the main checkout (first entry of `git worktree list`).

## Arguments

- `start [scope]` → clear the pause flag and start a loop in this session
- `stop [scope]` → set the pause flag and end this session's loop
- `status` (or empty) → report flags, loops and in-flight work, change nothing

`scope` is a milestone (`I2`, `I3`, …) or empty for all milestones. Lowercase it for the ref
name (`I2` → `pause-i2`).

## `stop [scope]`

1. Set the flag (unique commit, like a claim, so the push always creates a ref):
   ```bash
   git fetch -q origin
   ref=refs/heads/control/pause          # or control/pause-i2
   c=$(git commit-tree "origin/main^{tree}" -p origin/main -m "pause ichor-next $(date -Is)")
   git push --force origin "${c}:${ref}"
   ```
   Keep the braces in `"${c}:${ref}"` (zsh reads `$c:r` as a modifier).
2. End this session's own loop, if any: `CronList` → `CronDelete` every job whose prompt runs
   `/ichor-next`; for a self-paced loop call `ScheduleWakeup` with `stop: true`.
3. Report what is still in flight, it will finish on its own:
   - claims: `git ls-remote origin 'refs/heads/claim/*'`
   - open PRs: `gh pr list --state open --json number,title,headRefName`

## `start [scope]`

1. Clear the flags that block this scope: always `control/pause`, plus `control/pause-<scope>`
   when a scope is given. Deleting a missing ref fails harmlessly; ignore that error.
   ```bash
   git push origin --delete control/pause
   git push origin --delete control/pause-i2   # when scope is I2
   ```
   Clearing the global flag resumes **every** paused loop. If other milestone loops should stay
   paused, set their `control/pause-<milestone>` flags first (see `stop`).
2. Check this session does not already run one: `CronList`; if a job already runs
   `/ichor-next` with the same scope, say so and do not add a second.
3. Start the loop with the Skill tool: `loop` with args `/ichor-next <scope>` (no interval, so
   it self-paces: it ticks again when a PR is waiting on CI, and moves to the next issue right
   after a merge).
   **Model:** `/ichor-next` runs on Opus by default (its step 0). Start the loop in a session
   already on Opus (`/model opus`) so every tick runs inline; from any other model each tick
   delegates the issue to an Opus agent, which works but doubles the bookkeeping context.
   Never start the loop on Fable: that model is for `/ichor-plan`.
   Each tick is a full `/ichor-next` run: it reads the issue, its parent chain, siblings,
   relations and linked resources (ichor-next step 1.4) before claiming anything; a loop is not
   a reason to skip that.
4. Loops in other sessions resume by themselves at their next tick; ones that already ended
   (they exit when they see the flag) must be restarted there with `/ichor-loop start`.

## `status`

Report, without changing anything:

- flags: `git ls-remote origin 'refs/heads/control/*'` → "paused (all)", "paused: I2", or
  "running"
- this session's loop: `CronList` (and whether a self-paced wakeup is pending)
- in-flight claims with their age: `git ls-remote origin 'refs/heads/claim/*'`, then
  `git log -1 --format=%cr <sha>` after a fetch; flag claims older than 6 hours as stale
- open PRs: `gh pr list --state open`
