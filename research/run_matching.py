"""
End-to-end driver: evaluate the matcher on the labeled set, then run it on a
live snapshot of both venues and write the mapping table. Kept as a plain script
so the logic can be verified from the command line; the notebook mirrors it.
"""

from __future__ import annotations

import csv
import json
from datetime import datetime, timezone
from pathlib import Path

import matching as m

HERE = Path(__file__).parent
MIN_SCORE = 0.3


def _to_market(source: str, title: str, close: str) -> m.Market:
    return m.Market(
        source=source,
        market_id=title,
        title=title,
        close_time=datetime.fromisoformat(close).replace(tzinfo=timezone.utc),
    )


def evaluate(path: Path, min_score: float = MIN_SCORE) -> dict:
    tp = fp = tn = fn = 0
    misses, false_alarms = [], []
    with path.open() as f:
        for row in csv.DictReader(f):
            poly = _to_market("polymarket", row["poly_title"], row["poly_close"])
            kalshi = _to_market("kalshi", row["kalshi_title"], row["kalshi_close"])
            cand = m.score_pair(poly, kalshi)
            predicted = cand.passes_constraints and cand.score >= min_score
            actual = row["label"] == "1"
            if predicted and actual:
                tp += 1
            elif predicted and not actual:
                fp += 1
                false_alarms.append(row)
            elif not predicted and actual:
                fn += 1
                misses.append((row, cand))
            else:
                tn += 1

    precision = tp / (tp + fp) if (tp + fp) else 0.0
    recall = tp / (tp + fn) if (tp + fn) else 0.0
    f1 = 2 * precision * recall / (precision + recall) if (precision + recall) else 0.0
    return {
        "tp": tp, "fp": fp, "tn": tn, "fn": fn,
        "precision": precision, "recall": recall, "f1": f1,
        "misses": misses, "false_alarms": false_alarms,
    }


def run_live(min_score: float = MIN_SCORE) -> list[m.Candidate]:
    poly = m.fetch_polymarket(limit=200)
    kalshi = m.fetch_kalshi(limit=200)
    print(f"live: {len(poly)} polymarket markets, {len(kalshi)} kalshi markets")
    return m.best_matches(poly, kalshi, min_score=min_score)


def main() -> None:
    print("=== evaluation on labeled set ===")
    result = evaluate(HERE / "eval_set.csv")
    print(f"precision={result['precision']:.2f}  recall={result['recall']:.2f}  "
          f"f1={result['f1']:.2f}  (tp={result['tp']} fp={result['fp']} "
          f"tn={result['tn']} fn={result['fn']})")
    for row, cand in result["misses"]:
        print(f"  missed [{row['kind']}]: {row['poly_title'][:40]!r} <-> "
              f"{row['kalshi_title'][:40]!r} (score={cand.score:.2f})")
    for row in result["false_alarms"]:
        print(f"  false alarm [{row['kind']}]: {row['poly_title'][:40]!r} <-> "
              f"{row['kalshi_title'][:40]!r}")

    print("\n=== live snapshot ===")
    matches = run_live()
    print(f"matches found: {len(matches)}")
    mappings = [
        {
            "canonical_id": f"evt_{i}",
            "polymarket_id": c.polymarket.market_id,
            "kalshi_ticker": c.kalshi.market_id,
            "polymarket_title": c.polymarket.title,
            "kalshi_title": c.kalshi.title,
            "score": round(c.score, 3),
        }
        for i, c in enumerate(matches)
    ]
    out = HERE / "event_mappings.json"
    out.write_text(json.dumps(mappings, indent=2))
    print(f"wrote {out.name} ({len(mappings)} mappings)")


if __name__ == "__main__":
    main()
