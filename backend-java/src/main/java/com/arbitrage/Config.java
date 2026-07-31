package com.arbitrage;

public record Config(
        double minProfitThreshold,
        int updateIntervalMs,
        int websocketPort,
        boolean enableExecution
) {
    public static Config defaults() {
        return new Config(0.01, 100, 8080, false);
    }
}
