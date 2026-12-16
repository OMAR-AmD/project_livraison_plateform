package com.delivery.backend.modules.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Minimal OSRM route-geometry client used for route-deviation checks.
 *
 * <p>Asks for the full GeoJSON polyline of the expected driving route between
 * two points. Any failure (unreachable, timeout, malformed answer) is returned
 * as {@link Optional#empty()}; the caller reports the signal as unavailable
 * rather than inventing a deviation.
 */
@Component
public class OsrmRouteClient {

    private static final Logger log = LoggerFactory.getLogger(OsrmRouteClient.class);

    public record GeoPoint(double lat, double lng) {
    }

    public record RouteGeometry(List<GeoPoint> points, double distanceM) {
    }

    private final RestTemplate restTemplate;
    private final ObjectMapper mapper = new ObjectMapper();
    private final String baseUrl;

    public OsrmRouteClient(@Value("${application.osrm.base-url:http://localhost:5000}") String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(4000);
        this.restTemplate = new RestTemplate(factory);
        this.baseUrl = baseUrl;
    }

    public Optional<RouteGeometry> fetchRoute(double fromLat, double fromLng, double toLat, double toLng) {
        try {
            String url = String.format(Locale.ROOT,
                    "%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson",
                    baseUrl, fromLng, fromLat, toLng, toLat);
            String body = restTemplate.getForObject(url, String.class);
            if (body == null) {
                return Optional.empty();
            }
            JsonNode root = mapper.readTree(body);
            JsonNode routes = root.path("routes");
            if (!routes.isArray() || routes.isEmpty()) {
                return Optional.empty();
            }
            JsonNode route = routes.get(0);
            double distance = route.path("distance").asDouble(-1.0);
            JsonNode coords = route.path("geometry").path("coordinates");
            if (distance <= 0 || !coords.isArray() || coords.size() < 2) {
                return Optional.empty();
            }
            List<GeoPoint> points = new ArrayList<>(coords.size());
            for (JsonNode c : coords) {
                if (c.isArray() && c.size() >= 2) {
                    // GeoJSON is [lng, lat]; OSRM keeps the same order as its API.
                    points.add(new GeoPoint(c.get(1).asDouble(), c.get(0).asDouble()));
                }
            }
            return points.size() < 2
                    ? Optional.empty()
                    : Optional.of(new RouteGeometry(points, distance));
        } catch (Exception e) {
            log.debug("OSRM route geometry unavailable for {},{} -> {},{}: {}",
                    fromLat, fromLng, toLat, toLng, e.toString());
            return Optional.empty();
        }
    }
}
