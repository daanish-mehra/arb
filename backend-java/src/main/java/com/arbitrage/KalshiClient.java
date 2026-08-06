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

// polls Kalshi's REST /markets endpoint, one call gives bid/ask for every open market
public class KalshiClient {

    private static final String HOST = envOr("KALSHI_BASE_URL",
            "https://api.elections.kalshi.com/trade-api/v2");
    private static final Duration POLL_INTERVAL = Duration.ofSeconds(2);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();
    private final ObjectMapper mapper = new ObjectMapper();
    private final KalshiSigner signer = KalshiSigner.fromEnv();

    private final AtomicBoolean connected = new AtomicBoolean(false);
    private ScheduledExecutorService executor;
    private volatile Consumer<MarketData> updateCallback;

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
        if (signer.isEnabled()) {
            System.out.println("Kalshi: signing requests with key " + signer.keyId());
        } else {
            System.out.println("Kalshi: no credentials set, sending unauthenticated requests");
        }

        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "kalshi-poller");
            t.setDaemon(true);
            return t;
        });
        executor.scheduleWithFixedDelay(this::pollOnce, 0, POLL_INTERVAL.toMillis(), TimeUnit.MILLISECONDS);
        return true;
    }

    public void disconnect() {
        connected.set(false);
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private void pollOnce() {
        Consumer<MarketData> callback = updateCallback;
        if (callback == null) {
            return;
        }

        // mve_filter=exclude drops the illiquid multivariate combo markets
        String response = httpGet("/markets", "?status=open&limit=100&mve_filter=exclude");
        if (response == null || response.isEmpty()) {
            return;
        }

        try {
            JsonNode markets = mapper.readTree(response).path("markets");
            if (!markets.isArray()) {
                return;
            }
            for (JsonNode market : markets) {
                MarketData data = toMarketData(market);
                if (data != null) {
                    callback.accept(data);
                }
            }
        } catch (IOException e) {
            System.out.println("Kalshi: failed to parse markets response");
        }
    }

    private MarketData toMarketData(JsonNode market) {
        String ticker = market.path("ticker").asText("");
        if (ticker.isEmpty()) {
            return null;
        }

        String title = market.path("title").asText("");
        if (title.isEmpty()) {
            title = market.path("yes_sub_title").asText(ticker);
        }

        double bestBid = market.path("yes_bid_dollars").asDouble(0.0);
        double bestAsk = market.path("yes_ask_dollars").asDouble(0.0);
        double bidSize = market.path("yes_bid_size_fp").asDouble(0.0);
        double askSize = market.path("yes_ask_size_fp").asDouble(0.0);

        if (bestBid <= 0.0 && bestAsk <= 0.0) {
            return MarketData.invalid(Market.KALSHI, ticker, title);
        }

        return new MarketData(ticker, Market.KALSHI, title, bestBid, bestAsk, bidSize, askSize, true);
    }

    private String httpGet(String resource, String query) {
        try {
            long timestamp = System.currentTimeMillis();
            URI uri = URI.create(HOST + resource + query);
            // Kalshi signs the path including the /trade-api/v2 prefix, query stripped
            String signPath = uri.getPath();

            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(Duration.ofSeconds(5))
                    .GET();

            if (signer.isEnabled()) {
                builder.header("KALSHI-ACCESS-KEY", signer.keyId());
                builder.header("KALSHI-ACCESS-TIMESTAMP", String.valueOf(timestamp));
                builder.header("KALSHI-ACCESS-SIGNATURE", signer.sign(timestamp, "GET", signPath));
            }

            HttpResponse<String> response = httpClient.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                System.out.println("Kalshi: HTTP " + response.statusCode() + " from /markets");
                return null;
            }
            return response.body();
        } catch (IOException | InterruptedException e) {
            return null;
        }
    }

    private static String envOr(String name, String fallback) {
        String value = System.getenv(name);
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
