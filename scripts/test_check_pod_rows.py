"""Tests for check-pod-rows.py. Run: python3 -m unittest discover -s scripts -p 'test_*.py'"""

import importlib.util
import os
import tempfile
import unittest
from pathlib import Path

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("check_pod_rows", os.path.join(HERE, "check-pod-rows.py"))
check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check)

SCREEN = "app/src/main/java/name/levis/ichor/ui/workloads/SomeScreen.kt"
SWIFT_SCREEN = "ios/Ichor/Views/Kube/SomeView.swift"


class ProblemsTest(unittest.TestCase):
    def setUp(self):
        self._dir = tempfile.TemporaryDirectory()
        self.root = Path(self._dir.name)
        # Every allowlisted definition, as in the repo.
        for rel, pattern in check.ALLOW:
            path = self.root / rel
            path.parent.mkdir(parents=True, exist_ok=True)
            with path.open("a") as out:
                out.write(f"fun x() = {pattern}a)\n")

    def tearDown(self):
        self._dir.cleanup()

    def write(self, rel: str, text: str):
        path = self.root / rel
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)

    def test_the_allowlisted_definitions_pass(self):
        self.assertEqual(check.problems(self.root), [])

    def test_a_screen_calling_the_pod_sheet_fails_with_its_line(self):
        self.write(SCREEN, "@Composable\nfun Screen() {\n    PodSheet(pod, onDismiss = {})\n}\n")
        found = check.problems(self.root)
        self.assertEqual(len(found), 1)
        self.assertTrue(found[0].startswith(f"{SCREEN}:3: calls PodSheet("), found[0])

    def test_every_pattern_is_caught_on_both_platforms(self):
        for pattern in check.PATTERNS:
            with self.subTest(pattern=pattern):
                self.write(SCREEN, f"val x = {pattern}a)\n")
                self.write(SWIFT_SCREEN, f"let x = client.{pattern}a)\n")
                found = check.problems(self.root)
                self.assertEqual([line.split(":")[0] for line in found], [SCREEN, SWIFT_SCREEN])

    def test_the_shared_folders_may_call_everything(self):
        calls = "".join(f"{p}a)\n" for p in check.PATTERNS)
        self.write("app/src/main/java/name/levis/ichor/ui/pod/PodActionsHost.kt", calls)
        self.write("ios/Ichor/Views/Pod/PodActionsModel.swift", calls)
        self.assertEqual(check.problems(self.root), [])

    def test_a_longer_name_and_a_comment_are_not_calls(self):
        self.write(SCREEN, "ShowPodSheet(x)\nval r = PodSheetRequest(pod)\n// PodSheet(pod) opens it\n * PodLogSheet(pod)\n")
        self.assertEqual(check.problems(self.root), [])

    def test_an_allowlisted_file_calling_another_pattern_fails(self):
        rel = "app/src/main/java/name/levis/ichor/data/KubeRepository.kt"
        self.write(rel, "suspend fun deletePod(pod: KubePod) = Unit\nfun x() = PodSheet(pod)\n")
        found = check.problems(self.root)
        self.assertEqual(len(found), 1)
        self.assertTrue(found[0].startswith(f"{rel}:2: calls PodSheet("), found[0])

    def test_a_stale_allowlist_entry_fails(self):
        rel = "ios/Ichor/Services/TalosClient.swift"
        self.write(rel, "struct TalosClient {}\n")
        found = check.problems(self.root)
        self.assertEqual(found, [f"{rel}: allowlisted for deletePod( but no longer calls it; remove it from ALLOW"])


if __name__ == "__main__":
    unittest.main()
