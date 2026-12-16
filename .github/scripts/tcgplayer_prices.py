"""Writes the day's TCGplayer prices for Shufflingway's cards, which the Card Browser shows.

The app never asks TCGplayer or tcgcsv.com for prices. The workflow tcgplayer-prices.yml runs this
once a day, after tcgcsv.com publishes its daily mirror of TCGplayer's prices, and publishes the
file it writes to the repository's prices branch. The app downloads that one file.

Usage (from the repository root):

    python .github/scripts/tcgplayer_prices.py --out prices.json [--previous OLD.json]

It prices the products in the app's mapping (shufflingway/src/main/resources/data/
tcgplayer_products.json, which tools/tcgplayer_mapping.py generates), so the file holds a price
for the product each card's Buy button opens. With --previous, the file now published: if tcgcsv
has published nothing since, it makes no requests beyond last-updated.txt and writes nothing.

tcgcsv asks for a custom User-Agent, a pause between requests and at most one sync a day. A sync
is two requests plus one per set: about 40.

The file, keyed by TCGplayer product ID, with each printing TCGplayer lists (FFTCG has Normal and
Foil) and its market and lowest listed prices in US dollars; market is null when there have been
too few sales for one:

    {"asOf": "2026-12-16T20:06:25+00:00", "currency": "USD",
     "prices": {"132375": {"Normal": {"market": 0.99, "low": 0.52},
                           "Foil": {"market": 8.05, "low": 8.05}}, ...}}

asOf is when tcgcsv took the prices. Exits non-zero, writing nothing, when the prices it fetched
cover fewer than MIN_COVERAGE of the mapped products: the app then keeps the last good file.
"""

import argparse
import json
import os
import sys
import time
import urllib.request
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
MAPPING = ROOT / "shufflingway" / "src" / "main" / "resources" / "data" / "tcgplayer_products.json"

BASE = "https://tcgcsv.com"
CATEGORY = 24  # Final Fantasy TCG
USER_AGENT = "tcg-price-sync/1.0"
PAUSE_S = 0.25

# Below this share of the mapped products priced, the download is taken to have gone wrong.
MIN_COVERAGE = 0.9


def get(url, as_json=True):
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with urllib.request.urlopen(req, timeout=30) as resp:
        body = resp.read().decode("utf-8")
    if not as_json:
        return body
    data = json.loads(body)
    if not data.get("success", True):
        raise RuntimeError(f"{url}: {data.get('errors')}")
    return data


def as_of(stamp):
    """tcgcsv's last-updated.txt ("2026-12-16T20:06:25+0000") as ISO 8601 ("...+00:00")."""
    return datetime.strptime(stamp.strip(), "%Y-%m-%dT%H:%M:%S%z").isoformat()


def published_as_of(path):
    """The asOf of the file now published, or None if there is none or it cannot be read."""
    try:
        return json.loads(Path(path).read_text(encoding="utf-8")).get("asOf")
    except (OSError, ValueError):
        return None


def fetch_prices(wanted):
    """{productId: {subTypeName: {"market", "low"}}} for the products in wanted."""
    groups = get(f"{BASE}/tcgplayer/{CATEGORY}/groups")["results"]
    prices = {}
    for g in groups:
        time.sleep(PAUSE_S)
        for p in get(f"{BASE}/tcgplayer/{CATEGORY}/{g['groupId']}/prices")["results"]:
            if p["productId"] in wanted:
                prices.setdefault(p["productId"], {})[p["subTypeName"]] = {
                    "market": p["marketPrice"], "low": p["lowPrice"]}
    print(f"{len(groups)} sets, {len(groups) + 2} requests")
    return prices


def github_output(**values):
    """Hands values to later workflow steps, when run in GitHub Actions."""
    path = os.environ.get("GITHUB_OUTPUT")
    if path:
        with open(path, "a", encoding="utf-8") as f:
            for k, v in values.items():
                f.write(f"{k}={v}\n")


def main():
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    ap.add_argument("--out", type=Path, required=True, help="where to write the prices")
    ap.add_argument("--previous", type=Path, help="the file now published, to skip an unchanged day")
    ap.add_argument("--mapping", type=Path, default=MAPPING, help="serial -> product ID mapping")
    args = ap.parse_args()

    stamp = as_of(get(f"{BASE}/last-updated.txt", as_json=False))
    if args.previous and published_as_of(args.previous) == stamp:
        print(f"tcgcsv has published nothing since {stamp}; nothing to do")
        github_output(changed="false", as_of=stamp)
        return

    wanted = set(json.loads(args.mapping.read_text(encoding="utf-8"))["products"].values())
    prices = fetch_prices(wanted)
    coverage = len(prices) / len(wanted)
    print(f"priced {len(prices)} of {len(wanted)} mapped products ({coverage:.1%}), as of {stamp}")
    if coverage < MIN_COVERAGE:
        sys.exit(f"coverage under {MIN_COVERAGE:.0%}: not publishing")

    doc = {"asOf": stamp, "currency": "USD",
           "prices": {str(pid): prices[pid] for pid in sorted(prices)}}
    args.out.parent.mkdir(parents=True, exist_ok=True)
    with open(args.out, "w", encoding="utf-8", newline="\n") as f:
        f.write(json.dumps(doc, separators=(",", ":")))
        f.write("\n")
    github_output(changed="true", as_of=stamp)
    print(f"wrote {args.out}")


if __name__ == "__main__":
    main()
