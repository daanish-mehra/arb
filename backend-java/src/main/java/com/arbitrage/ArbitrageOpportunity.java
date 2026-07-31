package com.arbitrage;

public record ArbitrageOpportunity(
        String eventId,
        Market buyMarket,
        Market sellMarket,
        double buyPrice,
        double sellPrice,
        double profitPercentage,
        double maxSize
) {
}
