package com.delivery.backend.modules.ai;

import com.delivery.backend.modules.delivery.Delivery;
import org.springframework.stereotype.Service;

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
 */
@Service
public class RouteDeviationService {

    static final double MAX_OFF_ROUTE_M = 400.0;
    static final double MAX_DETOUR_RATIO = 1.8;
    static final double MIN_PATH_M = 200.0;
    private static final double EARTH_RADIUS_M = 6_371_000.0;

    private final RouteBreadcrumbStore breadcrumbs;
    private final OsrmRouteClient osrm;

    public RouteDeviationService(RouteBreadcrumbStore breadcrumbs, OsrmRouteClient osrm) {
        this.breadcrumbs = breadcrumbs;
        this.osrm = osrm;
    }

    public DeliveryIntegrityService.Signal evaluate(Delivery delivery) {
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
            return new DeliveryIntegrityService.Signal("ROUTE_DEVIATION", "Route deviation",
                    DeliveryIntegrityService.SignalState.NEUTRAL,
                    "Too little movement recorded (" + path.size() + " fixes, " + Math.round(pathM)
                            + " m) to measure route deviation.");
        }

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
        String detail = String.format(Locale.ROOT,
                "Path %.0f m over %d fixes vs OSRM route %.0f m; furthest fix %.0f m from the route; detour ratio %.2f.",
                pathM, path.size(), route.distanceM(), maxDeviation, ratio);
        return new DeliveryIntegrityService.Signal("ROUTE_DEVIATION", "Route deviation",
                raised ? DeliveryIntegrityService.SignalState.RAISED
                        : DeliveryIntegrityService.SignalState.CLEAR,
                detail);
    }

    private static DeliveryIntegrityService.Signal unavailable(String detail) {
        return new DeliveryIntegrityService.Signal("ROUTE_DEVIATION", "Route deviation",
                DeliveryIntegrityService.SignalState.UNAVAILABLE, detail);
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
