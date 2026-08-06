# Event Matching (offline)

The live engine groups markets by exact event-name string, so it never pairs the
same event across venues (Polymarket and Kalshi word things differently). This is
the offline step that pairs them: pull both venues' markets, normalize, and match
the ones that are the same real-world event. Output is a mapping table the engine
can load and group on.

Priority is precision over recall. A false match is a fake arbitrage signal, which
with real money is a real loss, so a high text score is never enough on its own:
candidate pairs also have to clear hard constraints (same resolution date, same
numeric strike) before they count as a match.

## Files

- `matching.py` — fetching, normalization, strike/date extraction, scoring, constraints
- `event_matching.ipynb` — the walkthrough: pull live data, normalize, evaluate, run
- `eval_set.csv` — hand-labeled pairs used to measure precision/recall
- `test_matching.py` — unit tests for the primitives
- `event_mappings.json` — generated output (canonical id ↔ polymarket id ↔ kalshi ticker)
- `run_matching.py` — command-line version of the notebook

## Run

```bash
pip install -r requirements.txt
python run_matching.py          # eval + live matching, writes event_mappings.json
pytest test_matching.py         # unit tests
jupyter notebook event_matching.ipynb
```

## Result

On the labeled set: precision 1.00, recall 0.71. The misses are heavy paraphrases
("cut interest rates" vs "decreases target rate") that lexical overlap can't bridge,
which is what motivates the Phase 2 stemming/embedding work. On a live snapshot the
matcher finds no cross-venue pairs, which is correct: the two venues' active books
barely overlap right now (Polymarket long-dated politics and threshold markets,
Kalshi short-dated daily price ranges and sports).

## Next

1. Phase 2 recall: stemming + embedding similarity, keeping the hard constraints as a gate.
2. Wire `event_mappings.json` into `ArbitrageEngine` (group by canonical id).
3. Curated overrides table for high-value pairs.
