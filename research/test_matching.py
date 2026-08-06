"""Unit tests for the matching primitives. Run with: pytest research/test_matching.py"""

from datetime import datetime, timezone

import matching as m


def market(title, close, source="polymarket"):
    return m.Market(source=source, market_id=title, title=title,
                    close_time=datetime(*close, tzinfo=timezone.utc))


def test_magnitude_suffix_canonicalizes():
    assert m.extract_strike("Will Bitcoin hit $150k by Dec 31?") == 150_000
    assert m.extract_strike("Bitcoin above $150,000 on Dec 31?") == 150_000
    assert m.extract_strike("BTC to close above 150k end of year?") == 150_000


def test_suffix_does_not_eat_following_word():
    # regression: "$3,000 by" must not read the 'b' in 'by' as a billions suffix
    assert m.extract_strike("Will Ethereum reach $3,000 by Dec 31?") == 3_000


def test_decimal_strike():
    assert m.extract_strike("Will over 2.5 maps be played?") == 2.5


def test_no_strike_returns_none():
    assert m.extract_strike("Will the next UK election be called?") is None


def test_aliases_and_month_abbrev_align_tokens():
    a = m.tokens("BTC above $150k on Dec 31, 2026?")
    b = m.tokens("Bitcoin above $150,000 on December 31, 2026?")
    assert "bitcoin" in a and "bitcoin" in b
    assert "december" in a and "december" in b


def test_years_and_days_are_not_tokens():
    toks = m.tokens("Macron out by December 31, 2026?")
    assert "2026" not in toks and "31" not in toks


def test_strike_mismatch_blocks_match():
    a = market("Will Ethereum reach $3,000 by Dec 31?", (2026, 12, 31))
    b = market("Ethereum above $2,000 on Dec 31?", (2026, 12, 31), source="kalshi")
    assert not m.strikes_compatible(a, b)


def test_date_mismatch_blocks_match():
    a = market("Will Bitcoin hit $150k by Dec 31?", (2026, 12, 31))
    b = market("Bitcoin above $150k on Aug 6?", (2026, 8, 6), source="kalshi")
    assert not m.dates_compatible(a, b)


def test_true_pair_scores_and_passes():
    a = market("Will Bitcoin hit $150k by December 31, 2026?", (2026, 12, 31))
    b = market("Bitcoin above $150,000 on Dec 31, 2026?", (2026, 12, 31), source="kalshi")
    cand = m.score_pair(a, b)
    assert cand.passes_constraints
    assert cand.score >= 0.3
