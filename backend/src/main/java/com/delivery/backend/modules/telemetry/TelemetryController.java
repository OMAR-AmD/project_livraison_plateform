package com.delivery.backend.modules.telemetry;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Admin-only replay of a delivery's GPS time series (InfluxDB gps_fix).
 * Lives under /api/v1/admin/** so the existing ADMIN rule applies.
 */
@RestController
@RequestMapping("/api/v1/admin/deliveries")
public class TelemetryController {

    private final GpsTimeSeriesStore gps;

    public TelemetryController(GpsTimeSeriesStore gps) {
        this.gps = gps;
    }

    @GetMapping("/{id}/gps-history")
    public ResponseEntity<Map<String, Object>> history(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "200") int limit) {
        List<GpsTimeSeriesStore.GpsPoint> points = gps.history(id, limit);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deliveryId", id);
        body.put("enabled", gps.isEnabled());
        body.put("count", points.size());
        body.put("points", points);
        return ResponseEntity.ok(body);
    }
}
