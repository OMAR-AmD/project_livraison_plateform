package com.delivery.backend.modules.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Stores the GPS breadcrumb of a delivery (lat/lng/at per broadcast) so route
 * deviation can be compared against OSRM after the trip.
 *
 * <p>Separate from {@link FraudTrailStore}: the score trail keeps movement
 * features and is the model's evidence; this list keeps coordinates and is the
 * geometry's evidence. Same TTL (6 h) and cap (120 fixes) so the two stay
 * aligned and both expire together.
 */
@Component
public class RouteBreadcrumbStore {

    private static final Logger log = LoggerFactory.getLogger(RouteBreadcrumbStore.class);

    static final String KEY_PREFIX = "trajet:path:";
    static final Duration TTL = Duration.ofHours(6);
    static final int MAX_POINTS = 120;

    private final StringRedisTemplate redis;
    private final ObjectMapper mapper = new ObjectMapper();

    public RouteBreadcrumbStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public record Breadcrumb(long at, double lat, double lng, String source) {
    }

    /** Backwards-compatible overload: unknown transport is tagged API. */
    public void record(UUID deliveryId, double lat, double lng, long at) {
        record(deliveryId, lat, lng, at, "API");
    }

    /**
     * Records one fix with its transport source (FIELD, SIMULATED, MQTT, API).
     * Never throws: a lost breadcrumb must not cost a broadcast.
     */
    public void record(UUID deliveryId, double lat, double lng, long at, String source) {
        try {
            String src = (source == null || source.isBlank()) ? "UNKNOWN" : source;
            String json = mapper.writeValueAsString(new Breadcrumb(at, lat, lng, src));
            String key = KEY_PREFIX + deliveryId;
            // LPUSH prepends, like the score trail; path() reverses before reading.
            redis.opsForList().leftPush(key, json);
            redis.opsForList().trim(key, 0, MAX_POINTS - 1L);
            redis.expire(key, TTL);
        } catch (Exception e) {
            log.warn("could not record route breadcrumb for delivery {}: {}", deliveryId, e.toString());
        }
    }

    /**
     * The breadcrumb trail oldest-first, an empty list when none exists, or
     * {@code null} when Redis could not be read. The null is deliberate: the
     * integrity panel must be able to tell "no path" from "could not ask".
     */
    public List<Breadcrumb> path(UUID deliveryId) {
        List<String> raw;
        try {
            raw = redis.opsForList().range(KEY_PREFIX + deliveryId, 0, MAX_POINTS - 1L);
        } catch (Exception e) {
            log.warn("could not read route breadcrumbs for delivery {}: {}", deliveryId, e.toString());
            return null;
        }
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<Breadcrumb> out = new ArrayList<>(raw.size());
        for (String s : raw) {
            try {
                JsonNode n = mapper.readTree(s);
                if (n.hasNonNull("lat") && n.hasNonNull("lng")) {
                    String source = n.hasNonNull("source") ? n.get("source").asText() : "UNKNOWN";
                    out.add(new Breadcrumb(
                            n.path("at").asLong(),
                            n.path("lat").asDouble(),
                            n.path("lng").asDouble(),
                            source));
                }
            } catch (Exception ignored) {
                // One corrupt breadcrumb must not drop the rest of the path.
            }
        }
        Collections.reverse(out);
        return out;
    }
}
