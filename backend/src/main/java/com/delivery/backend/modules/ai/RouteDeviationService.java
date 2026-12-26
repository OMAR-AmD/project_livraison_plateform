package com.delivery.backend.modules.ai;

import com.delivery.backend.modules.delivery.Delivery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Compares the recorded GPS breadcrumb against the OSRM route from pickup to
 * dropoff. Rule-based, with wide tolerances so an alternate street is not
 * treated as a deviation:
 *
 * <ul>
 *   <li>{@code RAISED} when the furthest fix is more than 400 m from the
 *       expected route, or the recorded path is more than 1.8x the OSRM
 *       distance;</li>
 *   <li>{@code CLEAR} when the path stays within both bounds;</li>
 *   <li>{@code NEUTRAL} when too little movement was recorded to judge;</li>
 *   <li>{@code UNAVAILABLE} when there is no breadcrumb trail (never driven or
 *       expired), no dropoff coordinate, or OSRM cannot be reached.</li>
 * </ul>
 *
 * <p>At delivery completion {@link #snapshot(Delivery)} stores the measured
 * numbers in Postgres ({@code route_deviation_snapshots}) so the signal keeps
 * reading {@code RAISED}/{@code CLEAR} after the 6 h Redis breadcrumbs expire.
 * When no snapshot exists, {@link #signalFor(Delivery)} falls back to a live
 * computation from Redis.
 */
@Service
public class RouteDeviationService {

    private static final Logger log = LoggerFactory.getLogger(RouteDeviationService.class);

    static final double MAX_OFF_ROUTE_M = 400.0;
    static final double MAX_DETOUR_RATIO = 1.8;
    static final double MIN_PATH_M = 200.0;
    private static final double EARTH_RADIUS_M = 6_371_000.0;

    private final RouteBreadcrumbStore breadcrumbs;
    private final OsrmRouteClient osrm;
    private final RouteDeviationSnapshotRepository snapshots;

    public RouteDeviationService(RouteBreadcrumbStore breadcrumbs,
                                 OsrmRouteClient osrm,
                                 RouteDeviationSnapshotRepository snapshots) {
        this.breadcrumbs = breadcrumbs;
        this.osrm = osrm;
        this.snapshots = snapshots;
    }

    /** Internal outcome: the signal plus the measured numbers when a comparison ran. */
    private record Outcome(DeliveryIntegrityService.Signal signal,
                           Double pathM, Double routeM, Double maxDeviationM,
                           Double detourRatio, Integer fixCount, String dataSource) {
    }

    /** Live signal from the Redis breadcrumb trail (no snapshot lookup). */
    public DeliveryIntegrityService.Signal evaluate(Delivery delivery) {
        return compute(delivery).signal();
    }

    /**
     * Signal for the admin panel: a durable snapshot from completion wins;
     * otherwise compute live from the breadcrumb trail while it is alive.
     */
    public DeliveryIntegrityService.Signal signalFor(Delivery delivery) {
        if (delivery.getId() != null) {
            Optional<RouteDeviationSnapshot> saved = snapshots.findByDeliveryId(delivery.getId());
            if (saved.isPresent()) {
                RouteDeviationSnapshot s = saved.get();
                DeliveryIntegrityService.SignalState state;
                try {
                    state = DeliveryIntegrityService.SignalState.valueOf(s.getState());
                } catch (IllegalArgumentException e) {
                    state = DeliveryIntegrityService.SignalState.UNAVAILABLE;
                }
                return new DeliveryIntegrityService.Signal("ROUTE_DEVIATION", "Route deviation",
                        state, "Recorded at completion: " + s.getDetail());
            }
        }
        return evaluate(delivery);
    }

    /**
     * Computes the check once at completion and stores the numbers. Never
     * throws: a lost snapshot must not fail the delivery confirmation. When the
     * comparison could not run (no breadcrumbs, OSRM down, too little movement)
     * nothing is stored, so a live attempt can still succeed later while the
     * Redis trail is alive.
     */
    public void snapshot(Delivery delivery) {
        if (delivery == null || delivery.getId() == null) {
            return;
        }
        try {
            Outcome outcome = compute(delivery);
            if (outcome.pathM() == null) {
                return;
            }
            RouteDeviationSnapshot snap = snapshots.findByDeliveryId(delivery.getId())
                    .orElseGet(RouteDeviationSnapshot::new);
            snap.setDeliveryId(delivery.getId());
            snap.setState(outcome.signal().state().name());
            snap.setDetail(outcome.signal().detail());
            snap.setPathM(outcome.pathM());
            snap.setRouteM(outcome.routeM());
            snap.setMaxDeviationM(outcome.maxDeviationM());
            snap.setDetourRatio(outcome.detourRatio());
            snap.setFixCount(outcome.fixCount());
            snap.setDataSource(outcome.dataSource());
            snap.setComputedAt(LocalDateTime.now());
            snapshots.save(snap);
        } catch (Exception e) {
            log.warn("could not persist route deviation snapshot for delivery {}: {}",
                    delivery.getId(), e.toString());
        }
    }

    private Outcome compute(Delivery delivery) {
        UUID deliveryId = delivery.getId();
        List<RouteBreadcrumbStore.Breadcrumb> path = breadcrumbs.path(deliveryId);
        if (path == null) {
            return unavailable("Route breadcrumb trail could not be read (Redis unreachable).");
        }
        if (path.size() < 3) {
            return unavailable("No GPS breadcrumb trail in memory (never driven, or expired after 6 h).");
        }
        if (delivery.getDropoffLat() == null || delivery.getDropoffLng() == null) {
            return unavailable("Dropoff coordinates are missing; no expected route to compare against.");
        }

        double pathM = 0.0;
        for (int i = 1; i < path.size(); i++) {
            pathM += haversineM(path.get(i - 1).lat(), path.get(i - 1).lng(),
                    path.get(i).lat(), path.get(i).lng());
        }
        if (pathM < MIN_PATH_M) {
            DeliveryIntegrityService.Signal signal = new DeliveryIntegrityService.Signal(
                    "ROUTE_DEVIATION", "Route deviation",
                    DeliveryIntegrityService.SignalState.NEUTRAL,
                    "Too little movement recorded (" + path.size() + " fixes, " + Math.round(pathM)
                            + " m) to measure route deviation.");
            return new Outcome(signal, null, null, null, null, null, null);
        }
        String dataSource = provenance(path);

        // The expected route starts at the pickup when coordinates exist; older
        // rows without them fall back to the first recorded fix.
        double fromLat = path.get(0).lat();
        double fromLng = path.get(0).lng();
        if (delivery.getPickupLat() != null && delivery.getPickupLng() != null) {
            fromLat = delivery.getPickupLat();
            fromLng = delivery.getPickupLng();
        }

        Optional<OsrmRouteClient.RouteGeometry> routeOpt = osrm.fetchRoute(
                fromLat, fromLng, delivery.getDropoffLat(), delivery.getDropoffLng());
        if (routeOpt.isEmpty()) {
            return unavailable("OSRM route unavailable; route deviation was not checked.");
        }
        OsrmRouteClient.RouteGeometry route = routeOpt.get();

        double maxDeviation = 0.0;
        for (RouteBreadcrumbStore.Breadcrumb b : path) {
            maxDeviation = Math.max(maxDeviation,
                    distanceToPolylineM(b.lat(), b.lng(), route.points()));
        }
        double ratio = pathM / route.distanceM();
        boolean raised = maxDeviation > MAX_OFF_ROUTE_M || ratio > MAX_DETOUR_RATIO;
        String provenanceNote = switch (dataSource) {
            case "FIELD" -> "";
            case "SIMULATED" -> " [provisional: simulated GPS, not field data]";
            default -> " [unverified GPS source]";
        };
        String detail = String.format(Locale.ROOT,
                "Path %.0f m over %d fixes vs OSRM route %.0f m; furthest fix %.0f m from the route; detour ratio %.2f.",
                pathM, path.size(), route.distanceM(), maxDeviation, ratio) + provenanceNote;
        DeliveryIntegrityService.Signal signal = new DeliveryIntegrityService.Signal(
                "ROUTE_DEVIATION", "Route deviation",
                raised ? DeliveryIntegrityService.SignalState.RAISED
                        : DeliveryIntegrityService.SignalState.CLEAR,
                detail);
        return new Outcome(signal, pathM, route.distanceM(), maxDeviation, ratio, path.size(), dataSource);
    }

    /**
     * Provenance of the breadcrumb trail: FIELD only when every fix came from a
     * real phone (source FIELD); SIMULATED when any fix came from the dashboard
     * simulator; otherwise UNVERIFIED.
     */
    static String provenance(List<RouteBreadcrumbStore.Breadcrumb> path) {
        boolean allField = !path.isEmpty();
        boolean anySimulated = false;
        for (RouteBreadcrumbStore.Breadcrumb b : path) {
            String s = b.source();
            if (!"FIELD".equals(s)) {
                allField = false;
            }
            if ("SIMULATED".equals(s)) {
                anySimulated = true;
            }
        }
        if (allField) {
            return "FIELD";
        }
        return anySimulated ? "SIMULATED" : "UNVERIFIED";
    }

    private static Outcome unavailable(String detail) {
        return new Outcome(new DeliveryIntegrityService.Signal(
                "ROUTE_DEVIATION", "Route deviation",
                DeliveryIntegrityService.SignalState.UNAVAILABLE, detail),
                null, null, null, null, null, null);
    }

    static double haversineM(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    /** Minimum distance in metres from a point to a lat/lng polyline. */
    static double distanceToPolylineM(double lat, double lng,
                                      List<OsrmRouteClient.GeoPoint> polyline) {
        double mPerDegLat = 111_320.0;
        double mPerDegLng = 111_320.0 * Math.cos(Math.toRadians(lat));
        double best = Double.MAX_VALUE;
        for (int i = 0; i + 1 < polyline.size(); i++) {
            OsrmRouteClient.GeoPoint a = polyline.get(i);
            OsrmRouteClient.GeoPoint b = polyline.get(i + 1);
            // Local equirectangular metres relative to the point being measured.
            double ax = (a.lng() - lng) * mPerDegLng;
            double ay = (a.lat() - lat) * mPerDegLat;
            double bx = (b.lng() - lng) * mPerDegLng;
            double by = (b.lat() - lat) * mPerDegLat;
            double dx = bx - ax;
            double dy = by - ay;
            double len2 = dx * dx + dy * dy;
            double t = len2 == 0.0 ? 0.0
                    : Math.max(0.0, Math.min(1.0, ((-ax) * dx + (-ay) * dy) / len2));
            double cx = ax + t * dx;
            double cy = ay + t * dy;
            best = Math.min(best, Math.hypot(cx, cy));
        }
        return best == Double.MAX_VALUE ? 0.0 : best;
    }
}
