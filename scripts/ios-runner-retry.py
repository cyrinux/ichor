#!/usr/bin/env python3
"""Re-runs the iOS workflow runs that failed only because GitHub had no macOS runner to give.

A job no hosted runner picks up within 15 minutes is ended by GitHub ("The job was not acquired
by Runner of type hosted even after multiple attempts") and fails its run, with no step run and
no setting to wait longer. `.github/workflows/ios-retry.yml` runs this to try again:

    scripts/ios-runner-retry.py [--dry-run]    # GITHUB_REPOSITORY and gh's GH_TOKEN set

A run is re-run (its failed jobs only) when all of these hold:
- every job of it that did not succeed was never acquired by a runner: a real failure (a test,
  a build, a lint) or a run cancelled by hand is never retried;
- its commit is still current: main's newest push run, or the head of an open pull request;
- it has had fewer than MAX_ATTEMPTS attempts.
"""

import argparse
import json
import os
import subprocess
import sys

WORKFLOW = "ios.yml"
MAX_ATTEMPTS = 6
NOT_ACQUIRED = "was not acquired by Runner"


def gh(path, method="GET"):
    out = subprocess.run(["gh", "api", "-X", method, path], check=True, stdout=subprocess.PIPE, text=True).stdout
    return json.loads(out) if out.strip() else None


def candidates(runs, open_heads):
    """The failed runs of current commits, from the workflow's runs, newest first."""
    seen_main = False
    found = []
    for run in runs:
        if run["event"] == "push" and run["head_branch"] == "main":
            current, seen_main = not seen_main, True
        elif run["event"] == "pull_request":
            current = run["head_sha"] in open_heads
        else:
            current = False
        if (current and run["status"] == "completed" and run["conclusion"] == "failure"
                and run["run_attempt"] < MAX_ATTEMPTS):
            found.append(run)
    return found


def only_lacked_runners(jobs, messages_of):
    """Whether every job that did not succeed was never acquired; messages_of(job id) gives its annotations."""
    bad = [job for job in jobs if job["conclusion"] not in ("success", "skipped")]
    return bool(bad) and all(
        job["conclusion"] == "cancelled" and any(NOT_ACQUIRED in m for m in messages_of(job["id"])) for job in bad)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--dry-run", action="store_true", help="only print what would be re-run")
    args = parser.parse_args()
    repo = f"repos/{os.environ['GITHUB_REPOSITORY']}"

    def messages_of(job_id):
        return [a["message"] for a in gh(f"{repo}/check-runs/{job_id}/annotations")]

    runs = gh(f"{repo}/actions/workflows/{WORKFLOW}/runs?per_page=100")["workflow_runs"]
    open_heads = {pull["head"]["sha"] for pull in gh(f"{repo}/pulls?state=open&per_page=100")}
    for run in candidates(runs, open_heads):
        what = f"run {run['id']} ({run['head_branch']}, attempt {run['run_attempt']} of {MAX_ATTEMPTS})"
        jobs = gh(f"{repo}/actions/runs/{run['id']}/jobs?per_page=100")["jobs"]
        if not only_lacked_runners(jobs, messages_of):
            print(f"{what}: a real failure, left alone")
        elif args.dry_run:
            print(f"{what}: no macOS runner, would re-run its failed jobs")
        else:
            gh(f"{repo}/actions/runs/{run['id']}/rerun-failed-jobs", "POST")
            print(f"::notice::{what}: no macOS runner, re-running its failed jobs")
    return 0


if __name__ == "__main__":
    sys.exit(main())
