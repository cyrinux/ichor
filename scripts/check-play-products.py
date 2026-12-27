#!/usr/bin/env python3
"""Checks fastlane/play-products.json, the Play products the `android products` lane applies.

Offline: the file parses, ids are unique and follow Play's id rules, prices and billing
periods are well formed, listings fit Play's lengths and use the store listing's locales, and
every product id docs/roadmap.json offers is in `one_time`. The lane runs this first and
refuses to talk to Play when it fails.

Run: python3 scripts/check-play-products.py
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PRODUCTS = Path("fastlane/play-products.json")
ROADMAP = Path("docs/roadmap.json")
METADATA = Path("fastlane/metadata/android")
DEFAULT_LOCALE = "en-US"

PRODUCT_ID = re.compile(r"^[a-z0-9][a-z0-9._]{0,138}$")
BASE_PLAN_ID = re.compile(r"^[a-z0-9][a-z0-9-]{0,62}$")
AMOUNT = re.compile(r"^\d+(\.\d{1,2})?$")
PERIODS = ("P1W", "P1M", "P3M", "P6M", "P1Y")
# A subscription's reference price is the base plan's price for "other regions", which
# Play holds in EUR and USD only.
SUBSCRIPTION_CURRENCIES = ("EUR", "USD")

# Play Console limits, in characters.
ONE_TIME_LIMITS = {"name": 55, "description": 200}
SUBSCRIPTION_LIMITS = {"title": 55, "description": 200}
MAX_BENEFITS, BENEFIT_LIMIT = 4, 40


def price_problems(where: str, price, currencies=None) -> list[str]:
    if not isinstance(price, dict):
        return [f"{where}: price must be an object with currency and amount"]
    found = []
    currency, amount = price.get("currency"), price.get("amount")
    if not isinstance(currency, str) or not re.fullmatch(r"[A-Z]{3}", currency):
        found.append(f"{where}: price currency must be three capital letters, got {currency!r}")
    elif currencies and currency not in currencies:
        found.append(f"{where}: a subscription price is in {' or '.join(currencies)}")
    if not isinstance(amount, str) or not AMOUNT.match(amount):
        found.append(f"{where}: price amount must look like 4 or 4.99, got {amount!r}")
    elif float(amount) <= 0:
        found.append(f"{where}: price amount must be above zero")
    return found


def listing_problems(product_id: str, listings, limits: dict, locales: set[str]) -> list[str]:
    if not isinstance(listings, dict) or not listings:
        return [f"{product_id}: listings must map locales to texts"]
    found = [] if DEFAULT_LOCALE in listings else [f"{product_id}: {DEFAULT_LOCALE} (the default language) has no listing"]
    for locale, listing in listings.items():
        where = f"{product_id}[{locale}]"
        if locale not in locales:
            found.append(f"{where}: not a locale of {METADATA.as_posix()}")
        for field, limit in limits.items():
            text = listing.get(field) if isinstance(listing, dict) else None
            if not isinstance(text, str) or not text.strip():
                found.append(f"{where}: {field} is missing")
            elif len(text) > limit:
                found.append(f"{where}: {field} is {len(text)} characters (limit {limit})")
        benefits = listing.get("benefits") if isinstance(listing, dict) else None
        if benefits is not None:
            if len(benefits) > MAX_BENEFITS:
                found.append(f"{where}: at most {MAX_BENEFITS} benefits")
            if any(len(b) > BENEFIT_LIMIT for b in benefits):
                found.append(f"{where}: benefit over {BENEFIT_LIMIT} characters")
    return found


def id_problems(ids: list[str]) -> list[str]:
    found = [f"{i}: product id appears twice" for i in sorted({i for i in ids if ids.count(i) > 1})]
    rule = "starts with a lowercase letter or digit, then lowercase letters, digits, _ or ."
    found += [f"{i}: a product id {rule}" for i in ids if not PRODUCT_ID.match(i)]
    return found


def subscription_problems(sub: dict, locales: set[str]) -> list[str]:
    sid = sub.get("id", "?")
    found = listing_problems(sid, sub.get("listings"), SUBSCRIPTION_LIMITS, locales)
    plans = sub.get("base_plans")
    if not isinstance(plans, list) or not plans:
        return found + [f"{sid}: base_plans must be a non-empty list"]
    plan_ids = [p.get("id", "") for p in plans]
    found += [f"{sid}: base plan id {i} appears twice" for i in sorted({i for i in plan_ids if plan_ids.count(i) > 1})]
    for plan in plans:
        where = f"{sid}/{plan.get('id')}"
        if not BASE_PLAN_ID.match(plan.get("id", "")):
            found.append(f"{where}: a base plan id is lowercase letters, digits and -")
        if plan.get("period") not in PERIODS:
            found.append(f"{where}: period must be one of {', '.join(PERIODS)}, got {plan.get('period')!r}")
        found += price_problems(where, plan.get("price"), SUBSCRIPTION_CURRENCIES)
    return found


def tax_problems(rate) -> list[str]:
    """prices_include_tax: the reference VAT rate the file prices include (the lane converts
    price / (1 + rate) for regions in another currency)."""
    if isinstance(rate, (int, float)) and not isinstance(rate, bool) and 0 <= rate < 1:
        return []
    return [f"prices_include_tax must be a VAT rate from 0 to below 1 (0.20 for 20 %), got {rate!r}"]


def roadmap_ids(root: Path) -> list[str]:
    roadmap = json.loads((root / ROADMAP).read_text(encoding="utf-8"))
    return list(roadmap.get("tips", [])) + [p for f in roadmap.get("features", []) for p in f.get("products", [])]


def problems(root: Path) -> list[str]:
    """One message per problem in the products file, sorted."""
    try:
        products = json.loads((root / PRODUCTS).read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as e:
        return [f"{PRODUCTS.as_posix()} is missing or not valid JSON: {e}"]
    locales = {p.name for p in (root / METADATA).iterdir() if p.is_dir()}
    one_time, subs = products.get("one_time"), products.get("subscriptions")
    found = []
    if not isinstance(one_time, list):
        found.append("one_time must be a list")
        one_time = []
    if not isinstance(subs, list):
        found.append("subscriptions must be a list")
        subs = []
    found += tax_problems(products.get("prices_include_tax", 0))
    found += id_problems([p.get("id", "") for p in one_time] + [s.get("id", "") for s in subs])
    for product in one_time:
        pid = product.get("id", "?")
        found += price_problems(pid, product.get("price"))
        found += listing_problems(pid, product.get("listings"), ONE_TIME_LIMITS, locales)
    for sub in subs:
        found += subscription_problems(sub, locales)
    have = {p.get("id") for p in one_time}
    found += [f"{i}: in {ROADMAP.as_posix()} but not in one_time" for i in roadmap_ids(root) if i not in have]
    return sorted(found)


def placeholders(products: dict) -> list[str]:
    """Prices still marked as placeholders: the lane will not apply the file while any is left."""
    marked = [p["id"] for p in products.get("one_time", []) if p.get("price", {}).get("placeholder")]
    marked += [
        f"{s['id']}/{b['id']}"
        for s in products.get("subscriptions", [])
        for b in s.get("base_plans", [])
        if b.get("price", {}).get("placeholder")
    ]
    return marked


def main() -> int:
    found = problems(ROOT)
    for p in found:
        print(p, file=sys.stderr)
    if found:
        print(f"fix {PRODUCTS.as_posix()}: the products lane refuses to run", file=sys.stderr)
        return 1
    marked = placeholders(json.loads((ROOT / PRODUCTS).read_text(encoding="utf-8")))
    if marked:
        print(f"placeholder prices (set them before applying): {', '.join(marked)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
