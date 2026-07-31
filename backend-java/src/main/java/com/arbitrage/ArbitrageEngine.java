package com.arbitrage;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Tracks the latest known price for each market and flags arbitrage
 * opportunities across markets that share the same event.
 */
public class ArbitrageEngine {

    private static final double FEE_RATE = 0.02;

    private final Config config;
    private final ConcurrentHashMap<String, MarketData> marketData = new ConcurrentHashMap<>();
    private volatile Consumer<ArbitrageOpportunity> opportunityCallback;

    public ArbitrageEngine(Config config) {
        this.config = config;
    }

    public void setOpportunityCallback(Consumer<ArbitrageOpportunity> callback) {
        this.opportunityCallback = callback;
    }

    public void updateMarketData(MarketData data) {
        if (data == null || !data.valid()) {
            return;
        }
        marketData.put(data.marketId(), data);
        checkForOpportunities();
    }

    private void checkForOpportunities() {
        Consumer<ArbitrageOpportunity> callback = opportunityCallback;
        if (callback == null) {
            return;
        }

        // Group by event so we only ever compare markets quoting the same event,
        // not every market against every other market.
        Map<String, List<MarketData>> byEvent = marketData.values().stream()
                .collect(Collectors.groupingBy(MarketData::eventName));

        for (List<MarketData> markets : byEvent.values()) {
            if (markets.size() < 2) {
                continue;
            }

            for (int i = 0; i < markets.size(); i++) {
                for (int j = i + 1; j < markets.size(); j++) {
                    MarketData a = markets.get(i);
                    MarketData b = markets.get(j);

                    if (a.market() == b.market()) {
                        continue;
                    }

                    // Check both directions: either side could be the cheaper one to buy on.
                    emitIfProfitable(a, b, callback);
                    emitIfProfitable(b, a, callback);
                }
            }
        }
    }

    private void emitIfProfitable(MarketData buy, MarketData sell, Consumer<ArbitrageOpportunity> callback) {
        double profit = computeProfit(buy, sell);
        if (profit > config.minProfitThreshold()) {
            callback.accept(new ArbitrageOpportunity(
                    buy.eventName(),
                    buy.market(),
                    sell.market(),
                    buy.bestAsk(),
                    sell.bestBid(),
                    profit,
                    computeMaxSize(buy, sell)
            ));
        }
    }

    double computeProfit(MarketData buy, MarketData sell) {
        if (buy.bestAsk() >= sell.bestBid()) {
            return 0.0;
        }

        double buyPrice = buy.bestAsk();
        double sellPrice = sell.bestBid();

        double buyFee = buyPrice * FEE_RATE;
        double sellFee = sellPrice * FEE_RATE;

        double netProfit = sellPrice - buyPrice - buyFee - sellFee;
        if (netProfit <= 0.0) {
            return 0.0;
        }

        return netProfit / buyPrice;
    }

    double computeMaxSize(MarketData buy, MarketData sell) {
        return Math.min(buy.askSize(), sell.bidSize());
    }
}
