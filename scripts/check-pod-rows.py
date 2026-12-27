#!/usr/bin/env python3
"""Every pod on screen goes through the shared pod component (rule 4 of "every pod opens the
same actions"): Android app/src/main/java/name/levis/ichor/ui/pod/ (PodLinkText,
Modifier.podTarget, PodListRow, LocalPodActions), iOS ios/Ichor/Views/Pod/ (PodLink, podTarget,
podRow, podActionsHost). A screen that opens the pod sheet, the actions menu, a pod shell, a
port-forward or deletes a pod by itself drifts from the others (another subset of actions,
other gestures), so this fails naming the file and line of each such call outside those
folders. The patterns are literal; ALLOW holds the few legitimate definitions, each with its
reason, and an entry that no longer matches anything fails too, so the list stays short. A hit
is fixed by moving the code into the shared folder, not by widening ALLOW.

Run: python3 scripts/check-pod-rows.py (or `just pod-rows-check`)."""

import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent

# Where the screens live: Kotlin sources of the app, Swift sources of the iOS app and its core.
SOURCES = {
    Path("app/src/main/java"): ".kt",
    Path("ios/Ichor"): ".swift",
    Path("ios/IchorCore/Sources"): ".swift",
}

# The shared pod component of each platform: it may call all of the below.
SHARED = (
    "app/src/main/java/name/levis/ichor/ui/pod/",
    "ios/Ichor/Views/Pod/",
)

# What only the pod component may call: its sheet, its menu, a deletion, a shell, a port-forward.
PATTERNS = (
    "PodSheet(",
    "PodLogSheet(",
    "PodLogsSheet(",
    "PodActionsMenu(",
    "deletePod(",
    "Routes.podShell(",
    "PodShellView(",
    "KubeBrowserRoutes.forward(",
    "PortForwardView(",
)

# (file, pattern) → why it is not a screen bypassing the component.
ALLOW = {
    ("app/src/main/java/name/levis/ichor/ui/Navigation.kt", "Routes.podShell("):
        "the navigation graph: builds the KubeLinks the pod component calls, and reopens a saved shell session",
    ("app/src/main/java/name/levis/ichor/ui/Navigation.kt", "KubeBrowserRoutes.forward("):
        "the navigation graph: builds the KubeLinks the pod component calls for Port-forward",
    ("app/src/main/java/name/levis/ichor/data/KubeRepository.kt", "deletePod("):
        "the repository implementing the deletion the pod component runs",
    ("ios/Ichor/Services/TalosClient.swift", "deletePod("):
        "the client implementing the deletion the pod component runs",
}

# A pattern not preceded by a letter, digit or "_": "PodSheet(" is not "ShowPodSheet(".
MATCHERS = {p: re.compile(r"(?<![A-Za-z0-9_])" + re.escape(p)) for p in PATTERNS}


def _is_comment(line: str) -> bool:
    stripped = line.lstrip()
    return stripped.startswith(("//", "*", "/*"))


def _files(root: Path):
    for base, suffix in SOURCES.items():
        folder = root / base
        if not folder.is_dir():
            continue
        for path in sorted(folder.rglob(f"*{suffix}")):
            yield path.relative_to(root).as_posix(), path


def problems(root: Path) -> list[str]:
    """One line per call outside the shared folders, then per allowlist entry matching nothing."""
    out = []
    used = set()
    for rel, path in _files(root):
        if rel.startswith(SHARED):
            continue
        for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), start=1):
            if _is_comment(line):
                continue
            for pattern, matcher in MATCHERS.items():
                if not matcher.search(line):
                    continue
                if (rel, pattern) in ALLOW:
                    used.add((rel, pattern))
                    continue
                out.append(
                    f"{rel}:{number}: calls {pattern} directly; show the pod through the shared pod component "
                    f"(Android ui/pod/, iOS Views/Pod/)"
                )
    for rel, pattern in sorted(set(ALLOW) - used):
        out.append(f"{rel}: allowlisted for {pattern} but no longer calls it; remove it from ALLOW")
    return out


def main() -> int:
    found = problems(ROOT)
    for line in found:
        print(line, file=sys.stderr)
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
