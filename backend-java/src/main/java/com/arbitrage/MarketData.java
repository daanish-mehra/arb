package com.arbitrage;

public record MarketData(
        String marketId,
        Market market,
        String eventName,
        double bestBid,
        double bestAsk,
        double bidSize,
        double askSize,
        boolean valid
) {
    public static MarketData invalid(Market market, String marketId, String eventName) {
        return new MarketData(marketId, market, eventName, 0.0, 0.0, 0.0, 0.0, false);
    }
}
