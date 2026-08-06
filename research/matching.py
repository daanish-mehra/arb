"""
Event matching between Polymarket and Kalshi.

The online engine matches markets by exact event-name string, which never fires
across venues because the two sites phrase the same event differently. This module
does the offline work: pull both venues' markets, normalize them, and pair up the
ones that are the same real-world event. The result is a mapping table the engine
can load and group on.

Design priority is precision over recall. A false match produces a fake arbitrage
signal, which with real money is a real loss, so a high text-similarity score is
never enough on its own: candidate pairs still have to clear hard constraints
(same resolution date, same numeric strike) before they count as a match.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from datetime import datetime, timezone

import requests

POLYMARKET_EVENTS_URL = "https://gamma-api.polymarket.com/events"
KALSHI_MARKETS_URL = "https://api.elections.kalshi.com/trade-api/v2/markets"

# words that carry no matching signal and just add noise to token overlap
STOPWORDS = {
    "will", "the", "a", "an", "be", "to", "of", "in", "on", "by", "at", "is",
    "are", "for", "and", "or", "this", "that", "than", "then", "with", "have",
    "has", "before", "after", "during", "any", "over", "under", "more", "less",
}

# domain synonyms, so the two venues' vocabularies line up on the key entity
ALIASES = {
    "btc": "bitcoin", "eth": "ethereum", "sol": "solana",
    "fomc": "fed", "usd": "dollar",
}

MONTHS = {
    "january": 1, "february": 2, "march": 3, "april": 4, "may": 5, "june": 6,
    "july": 7, "august": 8, "september": 9, "october": 10, "november": 11,
    "december": 12,
    "jan": 1, "feb": 2, "mar": 3, "apr": 4, "jun": 6, "jul": 7, "aug": 8,
    "sep": 9, "sept": 9, "oct": 10, "nov": 11, "dec": 12,
}

# month abbreviation -> full name, so "Dec" and "December" become the same token
MONTH_ABBR = {
    "jan": "january", "feb": "february", "mar": "march", "apr": "april",
    "jun": "june", "jul": "july", "aug": "august", "sep": "september",
    "sept": "september", "oct": "october", "nov": "november", "dec": "december",
}

_MAGNITUDE = {"k": 1e3, "m": 1e6, "b": 1e9, "bn": 1e9}


@dataclass(frozen=True)
class Market:
    source: str        # "polymarket" or "kalshi"
    market_id: str      # token id or ticker
    title: str          # raw question / title
    close_time: datetime | None  # resolution deadline, structured field from the API


# ---------------------------------------------------------------------------
# Fetching
# ---------------------------------------------------------------------------

def _parse_iso(ts: str | None) -> datetime | None:
    if not ts:
        return None
    try:
        return datetime.fromisoformat(ts.replace("Z", "+00:00")).astimezone(timezone.utc)
    except (ValueError, TypeError):
        return None


def fetch_polymarket(limit: int = 100, timeout: int = 10) -> list[Market]:
    resp = requests.get(
        POLYMARKET_EVENTS_URL,
        params={"active": "true", "closed": "false", "limit": limit},
        timeout=timeout,
    )
    resp.raise_for_status()
    markets: list[Market] = []
    for event in resp.json():
        for m in event.get("markets", []):
            if not m.get("active") or m.get("closed"):
                continue
            question = m.get("question", "")
            token_ids = m.get("clobTokenIds", "")
            if not question or not token_ids:
                continue
            try:
                token_id = re.findall(r'"(\d+)"', token_ids)[0]
            except IndexError:
                continue
            markets.append(Market(
                source="polymarket",
                market_id=token_id,
                title=question,
                close_time=_parse_iso(m.get("endDate")),
            ))
    return markets


def fetch_kalshi(limit: int = 100, timeout: int = 10) -> list[Market]:
    resp = requests.get(
        KALSHI_MARKETS_URL,
        params={"status": "open", "limit": limit, "mve_filter": "exclude"},
        timeout=timeout,
    )
    resp.raise_for_status()
    markets: list[Market] = []
    for m in resp.json().get("markets", []):
        ticker = m.get("ticker", "")
        title = m.get("title") or m.get("yes_sub_title") or ""
        if not ticker or not title:
            continue
        markets.append(Market(
            source="kalshi",
            market_id=ticker,
            title=title,
            close_time=_parse_iso(m.get("close_time")),
        ))
    return markets


# ---------------------------------------------------------------------------
# Normalization + structured extraction
# ---------------------------------------------------------------------------

def _fmt_number(value: float) -> str:
    return str(int(value)) if value == int(value) else str(value)


def _canon_numbers(text: str) -> str:
    """
    Rewrite every price/threshold to a single canonical 'n<value>' token so that
    '$150k', '$150,000' and '150k' all become 'n150000' and line up across venues.
    Years and bare day numbers are left alone (handled later in tokens()).
    """
    def money(mo: re.Match) -> str:
        value = float(mo.group(1).replace(",", ""))
        if mo.group(2):
            value *= _MAGNITUDE[mo.group(2)]
        return f" n{_fmt_number(value)} "

    # magnitude suffix must be adjacent and not run into the next word, so
    # "$3,000 by" is not read as 3000 billion off the 'b' in 'by'
    text = re.sub(r"\$\s?([\d,]+(?:\.\d+)?)(k|m|bn|b)?(?![a-z])", money, text)
    text = re.sub(r"\b(\d+(?:\.\d+)?)(k|m|bn|b)(?![a-z])",
                  lambda mo: f" n{_fmt_number(float(mo.group(1)) * _MAGNITUDE[mo.group(2)])} ", text)
    text = re.sub(r"\b(\d+\.\d+)\b", lambda mo: f" n{mo.group(1)} ", text)
    return text


def normalize_title(title: str) -> str:
    text = _canon_numbers(title.lower())
    text = re.sub(r"[^\w\s.]", " ", text)     # keep '.' for decimal strikes
    text = re.sub(r"\s+", " ", text).strip()
    words = []
    for w in text.split():
        w = MONTH_ABBR.get(w, w)
        w = ALIASES.get(w, w)
        words.append(w)
    return " ".join(words)


def tokens(title: str) -> set[str]:
    out = set()
    for t in normalize_title(title).split():
        if t in STOPWORDS:
            continue
        if re.fullmatch(r"\d+", t):     # bare integer: year, day, etc. (strikes are n-prefixed)
            continue
        out.add(t)
    return out


def extract_strike(title: str) -> float | None:
    """Numeric threshold in the question, e.g. 'over 2.5 maps' or '$150k'."""
    m = re.search(r"\bn(\d+(?:\.\d+)?)\b", normalize_title(title))
    return float(m.group(1)) if m else None


def resolution_date(market: Market) -> datetime | None:
    """
    Prefer the API's structured close_time. Fall back to a date parsed out of the
    title only when the structured field is missing.
    """
    if market.close_time is not None:
        return market.close_time
    return _date_from_text(market.title)


def _date_from_text(title: str) -> datetime | None:
    m = re.search(r"\b(" + "|".join(MONTHS) + r")\w*\s+(\d{1,2})?,?\s*(\d{4})", title.lower())
    if not m:
        return None
    month = MONTHS[m.group(1)]
    day = int(m.group(2)) if m.group(2) else 1
    year = int(m.group(3))
    try:
        return datetime(year, month, day, tzinfo=timezone.utc)
    except ValueError:
        return None


# ---------------------------------------------------------------------------
# Scoring + constraints
# ---------------------------------------------------------------------------

def token_similarity(a: str, b: str) -> float:
    """Jaccard overlap of content tokens, 0..1."""
    ta, tb = tokens(a), tokens(b)
    if not ta or not tb:
        return 0.0
    return len(ta & tb) / len(ta | tb)


def dates_compatible(a: Market, b: Market, tolerance_days: int = 3) -> bool:
    da, db = resolution_date(a), resolution_date(b)
    if da is None or db is None:
        return False
    return abs((da - db).days) <= tolerance_days


def strikes_compatible(a: Market, b: Market) -> bool:
    sa, sb = extract_strike(a.title), extract_strike(b.title)
    if sa is None or sb is None:
        return True  # no strike on one side is not a conflict
    return abs(sa - sb) < 1e-9


@dataclass(frozen=True)
class Candidate:
    polymarket: Market
    kalshi: Market
    score: float
    dates_ok: bool
    strikes_ok: bool

    @property
    def passes_constraints(self) -> bool:
        return self.dates_ok and self.strikes_ok


def score_pair(poly: Market, kalshi: Market) -> Candidate:
    return Candidate(
        polymarket=poly,
        kalshi=kalshi,
        score=token_similarity(poly.title, kalshi.title),
        dates_ok=dates_compatible(poly, kalshi),
        strikes_ok=strikes_compatible(poly, kalshi),
    )


def best_matches(
    polymarkets: list[Market],
    kalshis: list[Market],
    min_score: float = 0.3,
) -> list[Candidate]:
    """
    For each Polymarket market, the best Kalshi candidate that clears the score
    threshold and the hard constraints. Blocking: only pairs whose resolution
    dates are compatible are scored at all, which also keeps this from being a
    full O(n*m) text comparison.
    """
    matches: list[Candidate] = []
    for poly in polymarkets:
        best: Candidate | None = None
        for kalshi in kalshis:
            if not dates_compatible(poly, kalshi):
                continue
            cand = score_pair(poly, kalshi)
            if not (cand.strikes_ok and cand.score >= min_score):
                continue
            if best is None or cand.score > best.score:
                best = cand
        if best is not None:
            matches.append(best)
    return matches
