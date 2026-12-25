"""Tests for sync-app-icons.py. Run: python3 -m unittest discover -s scripts -p 'test_*.py'"""

import importlib.util
import os
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("sync_app_icons", os.path.join(HERE, "sync-app-icons.py"))
sync_app_icons = importlib.util.module_from_spec(spec)
spec.loader.exec_module(sync_app_icons)

COMMIT = "027db30230d2be317995629298d4e26e48fd5a6f"
RAW = f"https://forge.tedomum.net/acides/website/-/raw/{COMMIT}/"


class ForgeUrlsTest(unittest.TestCase):
    def test_day_and_night_files_of_one_pinned_project(self):
        day, night = sync_app_icons.source_urls(
            f"gl:acides/website@{COMMIT}/static/hiboo-dark.svg|static/hiboo-light.svg", {}, {})
        self.assertEqual(day, RAW + "static/hiboo-dark.svg")
        self.assertEqual(night, RAW + "static/hiboo-light.svg")

    def test_day_only_has_no_night_variant(self):
        day, night = sync_app_icons.source_urls(f"gl:acides/website@{COMMIT}/static/hiboo-dark.svg", {}, {})
        self.assertEqual(day, RAW + "static/hiboo-dark.svg")
        self.assertIsNone(night)

    def test_an_unknown_project_or_unpinned_commit_is_refused(self):
        for ref in ("gl:acides@main/static/hiboo-dark.svg", f"gl:acides/website/extra@{COMMIT}/x.svg",
                    f"gl:acides/website@{COMMIT[:12]}/x.svg"):
            self.assertIsNone(sync_app_icons.source_urls(ref, {}, {}))


if __name__ == "__main__":
    unittest.main()
