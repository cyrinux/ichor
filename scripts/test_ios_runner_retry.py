"""Tests for ios-runner-retry.py. Run: python3 -m unittest discover -s scripts -p 'test_*.py'"""

import importlib.util
import os
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("ios_runner_retry", os.path.join(HERE, "ios-runner-retry.py"))
retry = importlib.util.module_from_spec(spec)
spec.loader.exec_module(retry)

NO_RUNNER = "The job was not acquired by Runner of type hosted even after multiple attempts"


def run(run_id, event="push", branch="main", sha="a", conclusion="failure", status="completed", attempt=1):
    return {"id": run_id, "event": event, "head_branch": branch, "head_sha": sha,
            "conclusion": conclusion, "status": status, "run_attempt": attempt}


class CandidatesTest(unittest.TestCase):
    def ids(self, runs, open_heads=()):
        return [r["id"] for r in retry.candidates(runs, set(open_heads))]

    def test_only_the_newest_main_run(self):
        self.assertEqual(self.ids([run(2), run(1)]), [2])
        self.assertEqual(self.ids([run(2, conclusion="success"), run(1)]), [])
        self.assertEqual(self.ids([run(2, conclusion=None, status="in_progress"), run(1)]), [])

    def test_only_the_heads_of_open_pull_requests(self):
        runs = [run(3, "pull_request", "x", "new"), run(2, "pull_request", "x", "old"),
                run(1, "pull_request", "merged", "gone")]
        self.assertEqual(self.ids(runs, ["new"]), [3])

    def test_a_fork_branch_named_main_does_not_hide_main(self):
        self.assertEqual(self.ids([run(2, "pull_request", "main", "f"), run(1)]), [1])

    def test_attempts_are_bounded(self):
        self.assertEqual(self.ids([run(1, attempt=retry.MAX_ATTEMPTS - 1)]), [1])
        self.assertEqual(self.ids([run(1, attempt=retry.MAX_ATTEMPTS)]), [])


class OnlyLackedRunnersTest(unittest.TestCase):
    def verdict(self, *jobs):
        """jobs: (conclusion, annotation messages) pairs."""
        messages = [m for _, m in jobs]
        return retry.only_lacked_runners([{"id": i, "conclusion": c} for i, (c, _) in enumerate(jobs)],
                                         messages.__getitem__)

    def test_never_acquired(self):
        self.assertTrue(self.verdict(("success", []), ("cancelled", [NO_RUNNER, "capacity constraints"])))
        self.assertTrue(self.verdict(("cancelled", [NO_RUNNER]), ("cancelled", [NO_RUNNER])))

    def test_real_failures_and_manual_cancels(self):
        self.assertFalse(self.verdict(("failure", ["Process completed with exit code 1."])))
        self.assertFalse(self.verdict(("failure", ["exit code 1"]), ("cancelled", [NO_RUNNER])))
        self.assertFalse(self.verdict(("cancelled", ["The run was canceled by @someone."])))
        self.assertFalse(self.verdict(("success", []), ("skipped", [])))


if __name__ == "__main__":
    unittest.main()
