package core;

import java.io.*;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.*;
import java.util.HashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

public class AlorApiClient {
    private final HybridTradingSystem system = new HybridTradingSystem(100_000);

    private static final String REFRESH_TOKEN = "d048ce72-0c81-4568-93e6-dcf60444f860";
    private static final String CLIENT_ID = "ad26361901b049e69489";
    private static final String CLIENT_SECRET = "Q6XvCMYY9K2UtabE1IYPJInp8JrX+cRUvSeCk6ZrWSE=";

    private static final String REFRESH_URL = "https://oauth.alor.ru/refresh";
    private static final String BASE_URL = "https://api.alor.ru";

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private String accessToken;
    private long tokenExpiry = 0;

    private static final String LAST_TS_FILE = "last_timestamp.dat";
    private long lastProcessedTimestamp = 0;

    private static final Map<String, Integer> TF_MAP = new HashMap<>();
    static {
        TF_MAP.put("M1", 60);
        TF_MAP.put("M5", 300);
        TF_MAP.put("M10", 600);
        TF_MAP.put("M15", 900);
        TF_MAP.put("M30", 1800);
        TF_MAP.put("H1", 3600);
        TF_MAP.put("H4", 14400);
        TF_MAP.put("D1", 86400);
    }

    private final CandleBuilder candleBuilder;

    public AlorApiClient() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        this.objectMapper = new ObjectMapper();

        loadLastTimestamp();

        this.candleBuilder = new CandleBuilder(600, candle -> {
            ZoneId tz = ZoneId.of("Europe/Moscow");
            LocalDateTime ldt = LocalDateTime.ofInstant(candle.startTime, tz);
            System.out.printf("CANDLE [%s] O=%.2f H=%.2f L=%.2f C=%.2f V=%.0f%n",
                    ldt, candle.open, candle.high, candle.low, candle.close, candle.volume);

            system.processNewCandle(
                    ldt.toLocalDate(),
                    ldt.toLocalTime(),
                    candle.open, candle.high, candle.low,
                    candle.close, candle.volume
            );
        });

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("Flushing last candle...");
            candleBuilder.flush();
            saveLastTimestamp();
        }));
    }

    /** Загружаем исторические свечи для восстановления контекста */
    public void backfillHistory(String exchange, String symbol) {
        try {
            long now = Instant.now().getEpochSecond();
            long from = (lastProcessedTimestamp > 0)
                    ? lastProcessedTimestamp
                    : now - 6 * 3600;

            long step = 3600;
            int totalLoaded = 0;

            while (from < now) {
                long to = Math.min(from + step, now);

                String url = String.format(
                        "/md/v2/history?exchange=%s&symbol=%s&tf=1&from=%d&to=%d&format=Simple",
                        exchange, symbol, from, to
                );

                String json = get(url);
                JsonNode root = objectMapper.readTree(json);
                JsonNode candles = root.get("history");

                int loadedThisStep = 0;
                for (JsonNode c : candles) {
                    long ts = c.get("time").asLong();
                    if (ts <= lastProcessedTimestamp) continue;
                    processCandleNode(c);
                    loadedThisStep++;
                    totalLoaded++;
                }

                System.out.printf("📥 History %s - %s: %d candles\n",
                        Instant.ofEpochSecond(from),
                        Instant.ofEpochSecond(to),
                        loadedThisStep);

                from = to;
                Thread.sleep(200);
            }

            System.out.println("✅ Historical candlesticks loaded: " + totalLoaded);
        } catch (Exception e) {
            System.err.println("Error loading: " + e.getMessage());
        }
    }

    public void startRealtimeMode(String exchange, String symbol) {
        backfillHistory(exchange, symbol);
        System.out.println("=== STARTING REAL-TIME MODE ===");

        while (true) {
            try {
                checkIfNewDay();

                long now = Instant.now().getEpochSecond();
                long from = (lastProcessedTimestamp > 0) ? lastProcessedTimestamp : now - 600;

                String url = String.format(
                        "/md/v2/history?exchange=%s&symbol=%s&tf=1&from=%d&to=%d&format=Simple",
                        exchange, symbol, from, now
                );

                String json = get(url);
                JsonNode root = objectMapper.readTree(json);
                JsonNode candles = root.get("history");

                int loaded = 0;
                for (JsonNode c : candles) {
                    long ts = c.get("time").asLong();
                    if (ts <= lastProcessedTimestamp) continue;
                    processCandleNode(c);
                    loaded++;
                }

                if (loaded > 0) {
                    System.out.println("🔄 New candels: " + loaded);
                    saveLastTimestamp();
                }

                Thread.sleep(10_000);
            } catch (Exception e) {
                e.printStackTrace();
                try { Thread.sleep(5000); } catch (InterruptedException ignored) {}
            }
        }
    }

    private void processCandleNode(JsonNode c) {
        long ts = c.get("time").asLong();
        double open = c.get("open").asDouble();
        double high = c.get("high").asDouble();
        double low = c.get("low").asDouble();
        double close = c.get("close").asDouble();
        double vol = c.get("volume").asDouble();

        LocalDateTime ldt = LocalDateTime.ofInstant(Instant.ofEpochSecond(ts), ZoneId.of("Europe/Moscow"));
        system.processNewCandle(ldt.toLocalDate(), ldt.toLocalTime(), open, high, low, close, vol);

        lastProcessedTimestamp = ts;
    }

    /** Сбрасываем lastProcessedTimestamp при переходе на новый день */
    private void checkIfNewDay() {
        if (lastProcessedTimestamp == 0) return;
        LocalDate lastDate = Instant.ofEpochSecond(lastProcessedTimestamp)
                .atZone(ZoneId.of("Europe/Moscow")).toLocalDate();
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Moscow"));
        if (!today.equals(lastDate)) {
            System.out.println("🌅 New trading day - reset lastProcessedTimestamp");
            lastProcessedTimestamp = 0;
            saveLastTimestamp();
        }
    }

    private void saveLastTimestamp() {
        try (FileWriter writer = new FileWriter(LAST_TS_FILE)) {
            writer.write(Long.toString(lastProcessedTimestamp));
        } catch (IOException e) {
            System.err.println("Failed to save timestamp: " + e.getMessage());
        }
    }

    private void loadLastTimestamp() {
        File f = new File(LAST_TS_FILE);
        if (!f.exists()) return;
        try (BufferedReader reader = new BufferedReader(new FileReader(f))) {
            lastProcessedTimestamp = Long.parseLong(reader.readLine().trim());
            System.out.println("🔄 LastProcessedTimestamp restored: " + lastProcessedTimestamp);
        } catch (Exception e) {
            System.err.println("Error reading last_timestamp.dat: " + e.getMessage());
        }
    }

    public synchronized String getAccessToken() throws Exception {
        long now = System.currentTimeMillis();
        if (accessToken != null && now < tokenExpiry - 5000) return accessToken;

        String body = "{\"token\":\"" + REFRESH_TOKEN + "\"}";
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(REFRESH_URL))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) throw new RuntimeException("Failed to get access token");

        JsonNode root = objectMapper.readTree(resp.body());
        String token = root.has("AccessToken") ? root.get("AccessToken").asText() : root.get("access_token").asText();

        accessToken = token;
        tokenExpiry = now + (root.has("ExpiresIn") ? root.get("ExpiresIn").asLong() * 1000 : 3600_000);
        return accessToken;
    }

    public String get(String path) throws Exception {
        String token = getAccessToken();
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(BASE_URL + path))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json")
                .build();

        HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());

        if (resp.statusCode() == 401) {
            accessToken = null;
            token = getAccessToken();
            req = HttpRequest.newBuilder()
                    .uri(URI.create(BASE_URL + path))
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .header("Authorization", "Bearer " + token)
                    .header("Accept", "application/json")
                    .build();
            resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
        }

        if (resp.statusCode() != 200) {
            throw new RuntimeException("Request error: " + resp.statusCode());
        }

        return resp.body();
    }
}
