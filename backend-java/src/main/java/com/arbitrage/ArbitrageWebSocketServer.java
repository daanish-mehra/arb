package com.arbitrage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.java_websocket.WebSocket;
import org.java_websocket.handshake.ClientHandshake;
import org.java_websocket.server.WebSocketServer;

import java.io.IOException;
import java.net.InetSocketAddress;

// broadcasts market data and arb opportunities to connected clients
// format is {"type": "market_data" | "opportunity" | "pong", "data": {...}}
public class ArbitrageWebSocketServer extends WebSocketServer {

    private final ObjectMapper mapper = new ObjectMapper();

    public ArbitrageWebSocketServer(int port) {
        super(new InetSocketAddress(port));
    }

    @Override
    public void onOpen(WebSocket conn, ClientHandshake handshake) {
        System.out.println("Client connected: " + conn.getRemoteSocketAddress());
    }

    @Override
    public void onClose(WebSocket conn, int code, String reason, boolean remote) {
        System.out.println("Client disconnected: " + conn.getRemoteSocketAddress());
    }

    @Override
    public void onMessage(WebSocket conn, String message) {
        try {
            JsonNode node = mapper.readTree(message);
            if ("ping".equals(node.path("type").asText())) {
                ObjectNode pong = mapper.createObjectNode();
                pong.put("type", "pong");
                if (node.has("timestamp")) {
                    pong.set("timestamp", node.get("timestamp"));
                }
                conn.send(mapper.writeValueAsString(pong));
            }
        } catch (IOException e) {
            // Not JSON we care about; ignore.
        }
    }

    @Override
    public void onError(WebSocket conn, Exception ex) {
        System.out.println("WebSocket error: " + ex.getMessage());
    }

    @Override
    public void onStart() {
        System.out.println("WebSocket server started on port " + getPort());
    }

    public void broadcastOpportunity(ArbitrageOpportunity opp) {
        ObjectNode data = mapper.createObjectNode();
        data.put("event_id", opp.eventId());
        data.put("buy_market", opp.buyMarket().ordinal());
        data.put("sell_market", opp.sellMarket().ordinal());
        data.put("buy_price", opp.buyPrice());
        data.put("sell_price", opp.sellPrice());
        data.put("profit_percentage", opp.profitPercentage() * 100.0);
        data.put("max_size", opp.maxSize());

        broadcastEnvelope("opportunity", data);
    }

    public void broadcastMarketData(MarketData market) {
        ObjectNode data = mapper.createObjectNode();
        data.put("market_id", market.marketId());
        data.put("market", market.market().ordinal());
        data.put("event_name", market.eventName());
        data.put("best_bid", market.bestBid());
        data.put("best_ask", market.bestAsk());
        data.put("bid_size", market.bidSize());
        data.put("ask_size", market.askSize());

        broadcastEnvelope("market_data", data);
    }

    private void broadcastEnvelope(String type, ObjectNode data) {
        ObjectNode envelope = mapper.createObjectNode();
        envelope.put("type", type);
        envelope.set("data", data);
        try {
            broadcast(mapper.writeValueAsString(envelope));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to serialize " + type + " message", e);
        }
    }
}
