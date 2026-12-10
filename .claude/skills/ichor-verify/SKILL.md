---
name: ichor-verify
description: Close the "Unverified" handoffs the issue pipeline leaves behind - the checks that need a real Talos/Tailscale/Teleport proxy, a live Ollama port-forward, a cold simulator, or a rebuilt release APK - by running them on a host that has the toolchain, then writing the result back on the issue or PR. Use when the user says "verify", "close the unverified", "test it for real", "check release v1.2.3", "run the smoke test", "/ichor-verify".
---

# Ichor: run the checks that need a real environment, then record the result

Repo `cyrinux/ichor`, the main checkout (first entry of `git worktree list`). Every merged PR that could not be
verified where it was written says so in its **"Unverified"** section; the planning round folds
those into the "Waiting on a human" roll-up (From Linear CYR-588) but no issue tracks the individual ones. That debt is what this skill pays:
run the check for real, on the right host, and write the outcome where the next reader looks.

**A host without the toolchain or the cluster cannot verify anything.** The agent pod has no
Go/Java/Nix and no kubeconfig/talosconfig; from there, say the check is still unverified - never
"reason" it passes, never flip a `## Done when` box you did not run.

## Arguments

- empty → list the open unverified items (below) and ask which to run
- `<KEY>-123` / `#882` → verify that issue or PR's unverified items only
- `smoke [N]` → the demo smoke walk N times (default 1 on CI behaviour, `smoke 10` for a flake hunt)
- `release vX.Y.Z` → `just verify-release vX.Y.Z` (rebuild the tag unsigned, compare entry by entry)

## Where the unverified items live

- The **"Unverified"** section of merged PR bodies: `gh pr list --state merged --limit 50 --json
  number,body` and grep for `Unverified`.
- the "Waiting on a human" roll-up issue (From Linear CYR-588) and the open issues of the active milestone.
- Known ones from the last round: Teleport never signed in against a **real** proxy (#882);
  Ollama pull streaming through the proxy was **reasoned, not probed** (#877); the iOS smoke
  fix (#878) was never run **ten times** on a cold simulator.

## What needs which environment

| Check | Needs | Command |
|---|---|---|
| Android demo smoke | an emulator/AVD | `scripts/ui-smoke.sh` (CI job `ui-smoke`) |
| iOS demo smoke | a macOS simulator | `ios/IchorUITests/DemoSmokeTests` via `just ios-test` (retried once on CI) |
| iOS pure logic | macOS or Linux | `just ios-test-linux` |
| Talos features | a real cluster + talosconfig (roles: docs/roles.md) | drive the feature against it |
| Kubeconfig features | a real cluster + kubeconfig | drive the feature against it |
| Tailscale / Teleport | a real tailnet / proxy | sign in, read the exposed map / cert |
| Ollama | a reachable Ollama server | pull a model through the port-forward, watch progress |
| Reproducible release | Nix | `just verify-release vX.Y.Z` |
| Contract | any | `just contract-update` then the Kotlin/Swift tests |

## Steps

1. Pick the item (or the one named). Read the PR/issue body's "Unverified" text so you verify
   exactly what was left, not something adjacent.
2. Run it on the host that has the environment. Before a cluster/Talos/tailnet/proxy check,
   confirm the identity exists and what role it has (docs/roles.md); never point a destructive
   verb at a cluster you cannot name.
3. Write down **exactly** what ran: which host, which cluster/proxy/simulator, the command, the
   observed result. Distinguish "passed", "failed (this is a real bug → file it, don't fix here)",
   and "still cannot verify, because …".
4. Record it: a comment on the issue/PR (`POST issues/<id>/comments/` on Plane, or `gh pr comment`; same REST setup as `/ichor-next`: `PLANE_BASE_URL`, `PLANE_API_KEY` from the session environment) with that line; tick a
   `## Done when` box only for what you actually observed; if it failed, open or link the issue
   that tracks the real bug and say what it blocks.
5. A flake hunt (`smoke 10`) only concludes after N runs with the count stated (`8/10 passed` is
   not "fixed").

## Report

Per item: what was verified, where, the command, the outcome, and what (if anything) is still
unverified. Name the ones you could not run and why. Never claim a check you did not run.
