package com.arbitrage;

import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

public class Main {

    public static void main(String[] args) throws Exception {
        System.out.println("Cross-Market Arbitrage Platform");
        System.out.println("Starting...");

        Config config = Config.defaults();
        int wsPort = args.length > 0 ? Integer.parseInt(args[0]) : config.websocketPort();

        ArbitrageWebSocketServer server = new ArbitrageWebSocketServer(wsPort);
        ArbitrageEngine engine = new ArbitrageEngine(config);

        engine.setOpportunityCallback(opp -> {
            System.out.printf("Opportunity: %s - %.2f%% profit, buy at %.4f sell at %.4f%n",
                    opp.eventId(), opp.profitPercentage() * 100.0, opp.buyPrice(), opp.sellPrice());
            server.broadcastOpportunity(opp);
        });

        Consumer<MarketData> onMarketData = data -> {
            engine.updateMarketData(data);
            server.broadcastMarketData(data);
        };

        PolymarketClient polymarket = new PolymarketClient();
        polymarket.setUpdateCallback(onMarketData);

        KalshiClient kalshi = new KalshiClient();
        kalshi.setUpdateCallback(onMarketData);

        server.start();

        System.out.println("Connecting to Polymarket...");
        if (!polymarket.connect()) {
            System.out.println("Failed to connect");
            server.stop();
            return;
        }

        System.out.println("Connecting to Kalshi...");
        kalshi.connect();

        System.out.println("Running. WebSocket server on port " + wsPort + ". Press Ctrl+C to stop.");

        CountDownLatch shutdownLatch = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\nShutting down...");
            polymarket.disconnect();
            kalshi.disconnect();
            try {
                server.stop();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            System.out.println("Stopped.");
            shutdownLatch.countDown();
        }));

        shutdownLatch.await();
    }
}
