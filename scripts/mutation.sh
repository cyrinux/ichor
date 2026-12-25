#!/usr/bin/env bash
# Mutation tests of the Go core with Gremlins (settings and thresholds: go/.gremlins.yaml).
#
#   scripts/mutation.sh                          # the packages held to a threshold, ~4 min on 4 cores
#   scripts/mutation.sh ./kube/helm              # one package (and those below it)
#   scripts/mutation.sh --diff origin/main       # only the lines changed since origin/main
#   scripts/mutation.sh ./relay -o relay.json    # flags go to `gremlins unleash`
#
# Exits 10 when a package is below its threshold. Not part of ./build.sh check.
set -euo pipefail

# Run at a pinned version, checked by the Go checksum database, and kept out of go.mod: its
# dependencies are not the app's.
GREMLINS="github.com/go-gremlins/gremlins/cmd/gremlins@v0.10.2"

# Pure logic with its tests next to it. go/ichorgo is left out: its suite is too slow to run
# per mutant.
PACKAGES=(
  ./gitforge ./internal/cronexpr ./internal/httpx ./internal/quantity ./internal/upstream
  ./kube/argocd ./kube/flux ./kube/kubediff ./kube/netmap ./plugin/expr ./relay
)

cd "$(dirname "$0")/../go"

# A package given as an argument replaces the list.
for arg in "$@"; do
  if [[ "$arg" == ./* && -d "$arg" ]]; then
    PACKAGES=()
  fi
done

exec go run "$GREMLINS" unleash "${PACKAGES[@]}" "$@"
