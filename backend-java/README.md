# Arbitrage Platform Backend (Java)

Java port of the arbitrage detection backend. Polls Polymarket's public APIs for
order book data, detects cross-market arbitrage opportunities, and streams both
over a WebSocket server that the existing `frontend/` consumes unchanged.

## Stack

Java 17, Maven, [Java-WebSocket](https://github.com/TooTallNate/Java-WebSocket) for
the WebSocket server, Jackson for JSON, JUnit 5 for tests. Uses the built in
`java.net.http.HttpClient` to poll Polymarket's REST APIs, no extra HTTP dependency.

## Build

```bash
mvn package
```

## Test

```bash
mvn test
```

## Run

```bash
java -jar target/arbitrage-platform.jar [port]
```

Defaults to port 8080, matching the frontend's `ws://localhost:8080`.

## Notes

- Kalshi and PredictIt are in the `Market` enum but don't have clients yet, only
  Polymarket is live right now.
