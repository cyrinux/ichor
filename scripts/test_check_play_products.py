"""Tests for check-play-products.py. Run: python3 -m unittest discover -s scripts -p 'test_*.py'"""

import copy
import importlib.util
import json
import os
import tempfile
import unittest
from pathlib import Path

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("check_play_products", os.path.join(HERE, "check-play-products.py"))
check = importlib.util.module_from_spec(spec)
spec.loader.exec_module(check)

LISTING = {"name": "Tip: €2", "description": "A tip for the project."}
VALID = {
    "one_time": [
        {"id": "tip_2", "price": {"currency": "EUR", "amount": "2.00"}, "listings": {"en-US": LISTING}},
        {"id": "fund_relay_2", "price": {"currency": "EUR", "amount": "2.00"}, "listings": {"en-US": LISTING, "fr-FR": LISTING}},
    ],
    "subscriptions": [
        {
            "id": "plus",
            "listings": {"en-US": {"title": "Ichor Plus", "benefits": ["Funds development"], "description": "Perks."}},
            "base_plans": [
                {"id": "monthly", "period": "P1M", "price": {"currency": "EUR", "amount": "2.99", "placeholder": True}},
                {"id": "yearly", "period": "P1Y", "price": {"currency": "EUR", "amount": "29.99"}},
            ],
        }
    ],
}
ROADMAP = {"tips": ["tip_2"], "features": [{"id": "push-relay", "products": ["fund_relay_2"]}]}


class ProblemsTest(unittest.TestCase):
    def setUp(self):
        self._dir = tempfile.TemporaryDirectory()
        self.root = Path(self._dir.name)
        for locale in ("en-US", "fr-FR"):
            (self.root / "fastlane/metadata/android" / locale).mkdir(parents=True)
        (self.root / "docs").mkdir()
        self.write_roadmap(ROADMAP)

    def tearDown(self):
        self._dir.cleanup()

    def write_roadmap(self, roadmap):
        (self.root / "docs/roadmap.json").write_text(json.dumps(roadmap), encoding="utf-8")

    def problems(self, products):
        (self.root / "fastlane/play-products.json").write_text(json.dumps(products), encoding="utf-8")
        return check.problems(self.root)

    def test_valid_file(self):
        self.assertEqual(self.problems(VALID), [])

    def test_placeholders_are_listed(self):
        self.assertEqual(check.placeholders(VALID), ["plus/monthly"])

    def test_not_json(self):
        (self.root / "fastlane/play-products.json").write_text("{", encoding="utf-8")
        self.assertEqual(len(check.problems(self.root)), 1)
        self.assertIn("not valid JSON", check.problems(self.root)[0])

    def test_roadmap_product_missing(self):
        self.write_roadmap({"tips": ["tip_2", "tip_5"], "features": ROADMAP["features"]})
        self.assertEqual(self.problems(VALID), ["tip_5: in docs/roadmap.json but not in one_time"])

    def test_duplicate_and_invalid_ids(self):
        products = copy.deepcopy(VALID)
        products["one_time"].append(copy.deepcopy(products["one_time"][0]))
        products["one_time"][1]["id"] = "Fund-Relay"
        products["subscriptions"][0]["base_plans"][1]["id"] = "monthly"
        self.write_roadmap({"tips": ["tip_2"], "features": []})
        self.assertEqual(
            self.problems(products),
            [
                "Fund-Relay: a product id starts with a lowercase letter or digit, then lowercase letters, digits, _ or .",
                "plus: base plan id monthly appears twice",
                "tip_2: product id appears twice",
            ],
        )

    def test_prices(self):
        products = copy.deepcopy(VALID)
        products["one_time"][0]["price"] = {"currency": "eur", "amount": "2"}
        products["one_time"][1]["price"] = {"currency": "EUR", "amount": "0.00"}
        products["subscriptions"][0]["base_plans"][0]["price"] = {"currency": "GBP", "amount": "2.999"}
        self.assertEqual(
            self.problems(products),
            [
                "fund_relay_2: price amount must be above zero",
                "plus/monthly: a subscription price is in EUR or USD",
                "plus/monthly: price amount must look like 4 or 4.99, got '2.999'",
                "tip_2: price currency must be three capital letters, got 'eur'",
            ],
        )

    def test_prices_include_tax(self):
        for rate in (0, 0.2, 0.27):
            self.assertEqual(self.problems({**VALID, "prices_include_tax": rate}), [])
        for rate in (-0.1, 1, "0.2", True):
            self.assertEqual(
                self.problems({**VALID, "prices_include_tax": rate}),
                [f"prices_include_tax must be a VAT rate from 0 to below 1 (0.20 for 20 %), got {rate!r}"],
            )

    def test_locales_and_lengths(self):
        products = copy.deepcopy(VALID)
        products["one_time"][0]["listings"] = {"fr-FR": {"name": "n" * 56, "description": "d"}, "xx-YY": LISTING}
        sub = products["subscriptions"][0]
        sub["listings"]["en-US"]["benefits"] = ["b" * 41, "b", "b", "b", "b"]
        sub["base_plans"][1]["period"] = "P2Y"
        self.assertEqual(
            self.problems(products),
            [
                "plus/yearly: period must be one of P1W, P1M, P3M, P6M, P1Y, got 'P2Y'",
                "plus[en-US]: at most 4 benefits",
                "plus[en-US]: benefit over 40 characters",
                "tip_2: en-US (the default language) has no listing",
                "tip_2[fr-FR]: name is 56 characters (limit 55)",
                "tip_2[xx-YY]: not a locale of fastlane/metadata/android",
            ],
        )

    def test_missing_sections(self):
        self.assertEqual(
            self.problems({}),
            [
                "fund_relay_2: in docs/roadmap.json but not in one_time",
                "one_time must be a list",
                "subscriptions must be a list",
                "tip_2: in docs/roadmap.json but not in one_time",
            ],
        )


if __name__ == "__main__":
    unittest.main()
