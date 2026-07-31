package com.arbitrage;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArbitrageEngineTest {

    private static MarketData market(Market market, String id, String event, double bid, double ask, double bidSize, double askSize) {
        return new MarketData(id, market, event, bid, ask, bidSize, askSize, true);
    }

    @Test
    void detectsOpportunityAboveThreshold() {
        ArbitrageEngine engine = new ArbitrageEngine(new Config(0.01, 100, 8080, false));
        List<ArbitrageOpportunity> seen = new ArrayList<>();
        engine.setOpportunityCallback(seen::add);

        engine.updateMarketData(market(Market.POLYMARKET, "poly-1", "Event A", 0.40, 0.42, 100, 100));
        engine.updateMarketData(market(Market.KALSHI, "kalshi-1", "Event A", 0.50, 0.52, 100, 100));

        assertEquals(1, seen.size());
        ArbitrageOpportunity opp = seen.get(0);
        assertEquals(Market.POLYMARKET, opp.buyMarket());
        assertEquals(Market.KALSHI, opp.sellMarket());
        assertEquals(0.42, opp.buyPrice(), 1e-9);
        assertEquals(0.50, opp.sellPrice(), 1e-9);
        assertTrue(opp.profitPercentage() > 0.01);
    }

    @Test
    void detectsOpportunityRegardlessOfUpdateOrder() {
        ArbitrageEngine engine = new ArbitrageEngine(new Config(0.01, 100, 8080, false));
        List<ArbitrageOpportunity> seen = new ArrayList<>();
        engine.setOpportunityCallback(seen::add);

        engine.updateMarketData(market(Market.KALSHI, "kalshi-1", "Event A", 0.50, 0.52, 100, 100));
        engine.updateMarketData(market(Market.POLYMARKET, "poly-1", "Event A", 0.40, 0.42, 100, 100));

        assertEquals(1, seen.size());
        assertEquals(Market.POLYMARKET, seen.get(0).buyMarket());
        assertEquals(Market.KALSHI, seen.get(0).sellMarket());
    }

    @Test
    void ignoresOpportunityBelowThreshold() {
        ArbitrageEngine engine = new ArbitrageEngine(new Config(0.5, 100, 8080, false));
        List<ArbitrageOpportunity> seen = new ArrayList<>();
        engine.setOpportunityCallback(seen::add);

        engine.updateMarketData(market(Market.POLYMARKET, "poly-1", "Event A", 0.40, 0.42, 100, 100));
        engine.updateMarketData(market(Market.KALSHI, "kalshi-1", "Event A", 0.43, 0.45, 100, 100));

        assertTrue(seen.isEmpty());
    }

    @Test
    void ignoresSingleMarketWithNoCounterpart() {
        ArbitrageEngine engine = new ArbitrageEngine(Config.defaults());
        List<ArbitrageOpportunity> seen = new ArrayList<>();
        engine.setOpportunityCallback(seen::add);

        engine.updateMarketData(market(Market.POLYMARKET, "poly-1", "Event A", 0.40, 0.42, 100, 100));

        assertTrue(seen.isEmpty());
    }

    @Test
    void ignoresInvalidMarketData() {
        ArbitrageEngine engine = new ArbitrageEngine(Config.defaults());
        List<ArbitrageOpportunity> seen = new ArrayList<>();
        engine.setOpportunityCallback(seen::add);

        engine.updateMarketData(MarketData.invalid(Market.POLYMARKET, "poly-1", "Event A"));
        engine.updateMarketData(market(Market.KALSHI, "kalshi-1", "Event A", 0.50, 0.52, 100, 100));

        assertTrue(seen.isEmpty());
    }

    @Test
    void maxSizeIsSmallerOfBuyAskSizeAndSellBidSize() {
        ArbitrageEngine engine = new ArbitrageEngine(Config.defaults());
        List<ArbitrageOpportunity> seen = new ArrayList<>();
        engine.setOpportunityCallback(seen::add);

        engine.updateMarketData(market(Market.POLYMARKET, "poly-1", "Event A", 0.40, 0.42, 100, 30));
        engine.updateMarketData(market(Market.KALSHI, "kalshi-1", "Event A", 0.50, 0.52, 10, 100));

        assertEquals(1, seen.size());
        assertEquals(10.0, seen.get(0).maxSize(), 1e-9);
    }
}
