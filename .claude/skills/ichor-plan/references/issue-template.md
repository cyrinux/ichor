# Issue template (every leaf issue; a `Tracking:` parent uses the variant at the bottom)

Copy this into the Plane issue `description`, replacing every `<…>`. Keep the headings verbatim:
`/ichor-next` looks for `## Context`, `## Scope`, `## Done when`, `**Estimate:**` to decide an
issue is specified; a missing one makes the loop stop and ask.

```markdown
## Context

<Two to five sentences. First line: the user's own words if the issue came from them.
Why this matters for the person holding the phone during an incident. Roadmap code if any
(D3, S2, U1…) and the Plane page: "Plan: <title>" §<n>.>

## Where the code is today

* `go/ichorgo/<file>.go:<line>` `<Symbol>` — <what it does now; verified with grep in this run>
* `app/src/main/java/name/levis/ichor/<pkg>/<File>.kt` — <…>
* `ios/IchorCore/Sources/IchorCore/<File>.swift`, `ios/Ichor/Views/<Feature>View.swift` (Views is flat, one file per screen) — <…>
* Pattern to copy: PR #<n> "<title>" (<same shape: reader / mutation / Start-Run operation /
  screen / setting / background alert>): `<file1>`, `<file2>`, `<file3>`

## Scope

### Go (`go/ichorgo`)
- [ ] `func <Name>(configYAML, contextName, kubeServer string, <args…>) (string, error)` — <one line>;
      through `kubeReadJSON` (reads, with a `demo<Name>()` builder) or `kubeMutate` / `nodeAction`
      (mutations: refuse demo contexts with `errDemoUnavailable`, audit-log entry via `audit.go`, can-I gate via `kube_access.go`)
- [ ] JSON shape returned: `{ "<field>": … }` (list every field the apps will render)
- [ ] Table test with `httptest` in `<file>_test.go`; a `just probe <sub>` subcommand in `go/cmd/probe/cmd_<domain>.go` (registered in `commands.go`)
- [ ] Talos role / RBAC needed: <os:reader | os:operator | os:admin | verbs on resources>

### Android (`app/src/main/java/name/levis/ichor`)
- [ ] `data/<Domain>Repository.kt`: `suspend fun <name>(…)` wrapping the Go call; model in `model/<Domain>.kt`
- [ ] UI: `ui/<feature>/<Screen>.kt` (+ ViewModel), route in `ui/nav/Routes.kt` and `ui/Navigation.kt`
- [ ] Entry point: <which card / menu / tab the user taps to reach it>
- [ ] Strings in `app/src/main/res/values/strings.xml` (English only; `just i18n-check` must pass)
- [ ] Confirmation style if destructive: typed hostname (`HostnameConfirmDialog`) or plain

### iOS (`ios/`)
- [ ] `ios/Ichor/Services/TalosClient+<Domain>.swift` (an extension file per domain, like `TalosClient+ImageScan.swift`) or the domain store: call + Codable model in `ios/IchorCore/Sources/IchorCore/<Domain>.swift` (Linux-testable, keep logic here)
- [ ] View `ios/Ichor/Views/<Feature>View.swift` (+ sheets as separate files), route payload `Hashable`
- [ ] Strings in `ios/Ichor/Localizable.xcstrings` (multi-arg keys need an explicit `en` entry with `%1$@`)
- [ ] Confirmation style if destructive: `HostnameConfirmationSheet` or plain

### Docs
- [ ] README section "<name>" line; fastlane changelog line if user-visible (no CYR id, no competitor names)

## Out of scope

* <what not to start, with the follow-up issue id if it exists>

## Done when

* <observable behaviour 1, both platforms>
* <observable behaviour 2>
* Demo context shows sample data (reads) or is refused by `kubeMutate` / `nodeAction` with `errDemoUnavailable` (mutations; `isDemoContext` is the check)
* `./build.sh check` passes (read its exit code), `just i18n-check`, `just a11y-check`; iOS views compile on macOS CI

## Test plan

* Go: `go test ./... -run <Name>`; probe: `just probe <sub> -context <ctx>` against a local kind/minikube kubeconfig (flatten it, pass `-context`)
* Android: `./build.sh check`; manual: <2–3 taps to verify>
* iOS: `just ios-test-linux` for IchorCore; views on CI

## Resources

* <upstream API doc URL, from references/links.md>
* Plane page "Plan: <title>" (URL from the project's pages) §<n>, study "Axes of improvement" §<n>
* Related: <key>-<n> (<why>)

## Risks / gotchas

* <platform caveat 1: gomobile passes only strings/ints/bytes; return JSON>
* <caveat 2: no real cluster, company or account names in code, tests, commits>
* <caveat 3: PSA / RBAC / Talos role refusals and how to surface them>

**Estimate:** <S|M> · **Layers:** <go, android, ios>
```

## Tracking parent (title starts with `Tracking: `)

```markdown
## Problem

<Three to six sentences: the user-facing gap and why it is one feature, not one issue.>

## Where the code is today

<Same as above, for the whole feature.>

## Steps (sub-issues, in order)

1. <key>-<a> **<short name>**: <one line, what it unlocks>
2. <key>-<b> **<short name>**: <…>   (blocked by 1)
3. …

## Done when

<The whole feature, observable, both platforms.>

## Resources

<Shared links; each child repeats the ones it needs.>
```

Sizes: **S** ≈ a day or two, **M** ≈ a week across Go + both apps. **L** is not a leaf size:
split into S/M children. Go first, then Android and iOS in the same PR unless the parent says
"Go-only" (then the two app issues are separate children blocked by it).
