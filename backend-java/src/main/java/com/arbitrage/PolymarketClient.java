package com.arbitrage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

// just polls the REST APIs, not an actual websocket despite the name
public class PolymarketClient {

    private static final String GAMMA_MARKETS_URL =
            "https://gamma-api.polymarket.com/events?active=true&closed=false&limit=20";
    private static final String CLOB_BOOK_URL = "https://clob.polymarket.com/book?token_id=";
    private static final Duration DISCOVERY_INTERVAL = Duration.ofSeconds(60);
    private static final Duration POLL_INTERVAL = Duration.ofSeconds(2);
    private static final Duration MARKET_REQUEST_GAP = Duration.ofMillis(50);

    private record MarketInfo(String tokenId, String eventName) {
    }

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final ObjectMapper mapper = new ObjectMapper();

    private final AtomicBoolean connected = new AtomicBoolean(false);
    private ScheduledExecutorService executor;
    private volatile Consumer<MarketData> updateCallback;
    private volatile List<MarketInfo> trackedMarkets = List.of();

    public void setUpdateCallback(Consumer<MarketData> callback) {
        this.updateCallback = callback;
    }

    public boolean isConnected() {
        return connected.get();
    }

    public boolean connect() {
        if (!connected.compareAndSet(false, true)) {
            return true;
        }

        System.out.println("Discovering markets from Gamma API...");
        trackedMarkets = discoverMarkets();
        if (trackedMarkets.isEmpty()) {
            System.out.println("Warning: No markets discovered. Using fallback market.");
            trackedMarkets = List.of(new MarketInfo(
                    "93233117327291618289066315828674286787516183725243918731390800170422815079307",
                    "The Fantastic Four: First Steps"));
        } else {
            System.out.println("Discovered " + trackedMarkets.size() + " markets to track.");
        }

        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "polymarket-poller");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(this::pollOnce, 0, POLL_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
        executor.scheduleWithFixedDelay(this::rediscoverMarkets,
                DISCOVERY_INTERVAL.toSeconds(), DISCOVERY_INTERVAL.toSeconds(), TimeUnit.SECONDS);

        return true;
    }

    public void disconnect() {
        connected.set(false);
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private void rediscoverMarkets() {
        System.out.println("Re-discovering markets...");
        List<MarketInfo> discovered = discoverMarkets();
        if (!discovered.isEmpty()) {
            trackedMarkets = discovered;
            System.out.println("Now tracking " + trackedMarkets.size() + " markets.");
        }
    }

    private void pollOnce() {
        Consumer<MarketData> callback = updateCallback;
        if (callback == null) {
            return;
        }

        for (MarketInfo market : trackedMarkets) {
            MarketData data = fetchOrderBook(market);
            callback.accept(data);
            sleep(MARKET_REQUEST_GAP);
        }
    }

    private MarketData fetchOrderBook(MarketInfo market) {
        String response = httpGet(CLOB_BOOK_URL + market.tokenId());
        if (response == null || response.isEmpty() || response.contains("\"error\"")) {
            return MarketData.invalid(Market.POLYMARKET, market.tokenId(), market.eventName());
        }

        try {
            JsonNode root = mapper.readTree(response);
            double bestBid = 0.0;
            double bestAsk = 0.0;
            double bidSize = 0.0;
            double askSize = 0.0;

            JsonNode bids = root.path("bids");
            if (bids.isArray() && bids.size() > 0) {
                bestBid = bids.get(0).path("price").asDouble(0.0);
                bidSize = bids.get(0).path("size").asDouble(0.0);
            }

            JsonNode asks = root.path("asks");
            if (asks.isArray() && asks.size() > 0) {
                bestAsk = asks.get(0).path("price").asDouble(0.0);
                askSize = asks.get(0).path("size").asDouble(0.0);
            }

            if (bestBid <= 0.0 && bestAsk <= 0.0) {
                return MarketData.invalid(Market.POLYMARKET, market.tokenId(), market.eventName());
            }

            System.out.printf("Market: %-40s | Bid: %.4f | Ask: %.4f | Prob: %.2f%%%n",
                    truncate(market.eventName(), 40), bestBid, bestAsk, (bestBid + bestAsk) / 2.0 * 100.0);

            return new MarketData(market.tokenId(), Market.POLYMARKET, market.eventName(),
                    bestBid, bestAsk, bidSize, askSize, true);
        } catch (IOException e) {
            return MarketData.invalid(Market.POLYMARKET, market.tokenId(), market.eventName());
        }
    }

    private List<MarketInfo> discoverMarkets() {
        List<MarketInfo> markets = new ArrayList<>();
        String response = httpGet(GAMMA_MARKETS_URL);
        if (response == null || response.isEmpty()) {
            System.out.println("Gamma API returned empty response");
            return markets;
        }

        try {
            JsonNode events = mapper.readTree(response);
            if (!events.isArray()) {
                System.out.println("Gamma API response is not an array");
                return markets;
            }

            for (JsonNode event : events) {
                JsonNode eventMarkets = event.path("markets");
                if (!eventMarkets.isArray()) {
                    continue;
                }

                for (JsonNode market : eventMarkets) {
                    if (!market.path("active").asBoolean(false)) {
                        continue;
                    }
                    if (market.path("closed").asBoolean(false)) {
                        continue;
                    }
                    if (!market.path("enableOrderBook").asBoolean(false)) {
                        continue;
                    }

                    String question = market.path("question").asText("");
                    String clobTokenIdsRaw = market.path("clobTokenIds").asText("");
                    if (question.isEmpty() || clobTokenIdsRaw.isEmpty()) {
                        continue;
                    }

                    JsonNode tokenIds = mapper.readTree(clobTokenIdsRaw);
                    if (!tokenIds.isArray() || tokenIds.isEmpty()) {
                        continue;
                    }

                    String tokenId = tokenIds.get(0).asText("");
                    if (!tokenId.isEmpty()) {
                        markets.add(new MarketInfo(tokenId, question));
                    }
                }
            }
        } catch (IOException e) {
            System.out.println("Failed to parse Gamma API JSON response");
        }

        return markets;
    }

    private String httpGet(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            return response.body();
        } catch (IOException | InterruptedException e) {
            return null;
        }
    }

    private static String truncate(String s, int maxLen) {
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
