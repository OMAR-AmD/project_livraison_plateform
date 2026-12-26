package com.delivery.backend.modules.telemetry;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * GPS fixes as a time series: every IN_TRANSIT position is appended to
 * InfluxDB (measurement {@code gps_fix}, bucket {@code gps}) and can be
 * replayed for one delivery.
 *
 * <p>Why a time-series store and not rows in Postgres: positions arrive per
 * courier every few seconds and are only ever queried by time window +
 * delivery; a TSDB stores exactly that shape (tags, fields, timestamp).
 *
 * <p>Best-effort by contract: when the store is disabled or unreachable the
 * courier broadcast still succeeds. {@link #record} never throws; {@link #history}
 * answers an empty list rather than failing an admin panel.
 */
@Component
public class GpsTimeSeriesStore {

    private static final Logger log = LoggerFactory.getLogger(GpsTimeSeriesStore.class);

    public record GpsPoint(Instant at, double lat, double lng,
                           double speedMps, double score, boolean flagged) {
    }

    private final boolean enabled;
    private final String url;
    private final String token;
    private final String org;
    private final String bucket;
    private final RestTemplate restTemplate;
    private final ObjectMapper mapper = new ObjectMapper();

    public GpsTimeSeriesStore(
            @Value("${application.telemetry.influx.enabled:false}") boolean enabled,
            @Value("${application.telemetry.influx.url:http://localhost:8086}") String url,
            @Value("${application.telemetry.influx.token:}") String token,
            @Value("${application.telemetry.influx.org:swiftdeliver}") String org,
            @Value("${application.telemetry.influx.bucket:gps}") String bucket) {
        this.enabled = enabled;
        this.url = url;
        this.token = token;
        this.org = org;
        this.bucket = bucket;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(2500);
        this.restTemplate = new RestTemplate(factory);
    }

    public boolean isEnabled() {
        return enabled;
    }

    /** Appends one fix. Never throws: telemetry loss must not cost a broadcast. */
    public void record(UUID deliveryId, UUID courierId, String source,
                       double lat, double lng, double speedMps, double score, boolean flagged) {
        if (!enabled || deliveryId == null) {
            return;
        }
        try {
            String line = lineProtocol(deliveryId, courierId, source, lat, lng,
                    speedMps, score, flagged, System.currentTimeMillis());
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.TEXT_PLAIN);
            headers.set("Authorization", "Token " + token);
            String uri = url + "/api/v2/write?org="
                    + URLEncoder.encode(org, StandardCharsets.UTF_8)
                    + "&bucket=" + URLEncoder.encode(bucket, StandardCharsets.UTF_8)
                    + "&precision=ms";
            restTemplate.postForEntity(uri, new HttpEntity<>(line, headers), String.class);
        } catch (Exception e) {
            log.debug("gps time-series write skipped: {}", e.toString());
        }
    }

    /** Latest N fixes of one delivery, oldest first. Empty when unavailable. */
    public List<GpsPoint> history(UUID deliveryId, int limit) {
        if (!enabled || deliveryId == null) {
            return List.of();
        }
        try {
            int n = Math.max(1, Math.min(limit, 1000));
            String flux = "from(bucket: \"" + bucket + "\")\n"
                    + "  |> range(start: -24h)\n"
                    + "  |> filter(fn: (r) => r._measurement == \"gps_fix\")\n"
                    + "  |> filter(fn: (r) => r.delivery_id == \"" + deliveryId + "\")\n"
                    + "  |> pivot(rowKey:[\"_time\"], columnKey: [\"_field\"], valueColumn: \"_value\")\n"
                    + "  |> sort(columns: [\"_time\"])\n"
                    + "  |> limit(n: " + n + ")";
            String body = mapper.writeValueAsString(Map.of(
                    "query", flux,
                    "dialect", Map.of("annotations", List.of("datatype"), "header", true)));
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setAccept(List.of(MediaType.parseMediaType("text/csv")));
            headers.set("Authorization", "Token " + token);
            ResponseEntity<String> response = restTemplate.exchange(
                    url + "/api/v2/query?org=" + URLEncoder.encode(org, StandardCharsets.UTF_8),
                    HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
            return parseCsv(response.getBody());
        } catch (Exception e) {
            log.debug("gps time-series query failed: {}", e.toString());
            return List.of();
        }
    }

    /** Influx line protocol for one fix. Package-visible so it can be tested. */
    static String lineProtocol(UUID deliveryId, UUID courierId, String source,
                               double lat, double lng, double speedMps, double score,
                               boolean flagged, long epochMs) {
        String src = (source == null || source.isBlank())
                ? "API"
                : source.replaceAll("[^A-Za-z0-9_-]", "_");
        String courier = courierId == null ? "none" : courierId.toString();
        return String.format(Locale.ROOT,
                "gps_fix,delivery_id=%s,courier_id=%s,source=%s "
                        + "lat=%.6f,lng=%.6f,speed_mps=%.3f,score=%.4f,flagged=%di %d",
                deliveryId, courier, src, lat, lng, speedMps, score, flagged ? 1 : 0, epochMs);
    }

    /**
     * Parses Influx annotated CSV (Flux result) into points. Annotation rows
     * start with '#'; the header is recognised by carrying _time, lat and lng
     * so repeated annotation blocks are harmless.
     */
    static List<GpsPoint> parseCsv(String csv) {
        List<GpsPoint> out = new ArrayList<>();
        if (csv == null) {
            return out;
        }
        Map<String, Integer> index = null;
        for (String raw : csv.split("\\r?\\n")) {
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] cols = line.split(",", -1);
            if (contains(cols, "_time") && contains(cols, "lat") && contains(cols, "lng")) {
                index = new HashMap<>();
                for (int i = 0; i < cols.length; i++) {
                    index.put(cols[i], i);
                }
                continue;
            }
            if (index == null) {
                continue;
            }
            try {
                String time = cols[index.get("_time")];
                double lat = Double.parseDouble(cols[index.get("lat")]);
                double lng = Double.parseDouble(cols[index.get("lng")]);
                double speed = index.containsKey("speed_mps")
                        ? numberOrZero(cols[index.get("speed_mps")]) : 0.0;
                double score = index.containsKey("score")
                        ? numberOrZero(cols[index.get("score")]) : 0.0;
                boolean flagged = false;
                if (index.containsKey("flagged")) {
                    String f = cols[index.get("flagged")];
                    flagged = "1".equals(f) || "true".equalsIgnoreCase(f) || "1.0".equals(f);
                }
                out.add(new GpsPoint(Instant.parse(time), lat, lng, speed, score, flagged));
            } catch (Exception ignored) {
                // One malformed row must not lose the replay.
            }
        }
        return out;
    }

    private static boolean contains(String[] cols, String name) {
        for (String c : cols) {
            if (name.equals(c)) {
                return true;
            }
        }
        return false;
    }

    private static double numberOrZero(String s) {
        try {
            return Double.parseDouble(s);
        } catch (Exception e) {
            return 0.0;
        }
    }
}
