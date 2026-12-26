package com.delivery.backend.modules.ai;

import com.delivery.backend.modules.delivery.Delivery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RouteDeviationServiceTest {

    private RouteBreadcrumbStore breadcrumbs;
    private OsrmRouteClient osrm;
    private RouteDeviationSnapshotRepository snapshots;
    private RouteDeviationService service;
    private UUID deliveryId;

    // A straight east-west line; 0.01 degrees of longitude is ~928 m at 33.5 N.
    private static final double LAT = 33.5;
    private static final double LNG0 = -7.600;
    private static final double LNG1 = -7.590;
    private static final double ROUTE_M = 928.0;

    @BeforeEach
    void setUp() {
        breadcrumbs = mock(RouteBreadcrumbStore.class);
        osrm = mock(OsrmRouteClient.class);
        snapshots = mock(RouteDeviationSnapshotRepository.class);
        service = new RouteDeviationService(breadcrumbs, osrm, snapshots);
        deliveryId = UUID.randomUUID();
    }

    private static Delivery delivery(Double pickupLat, Double pickupLng, Double dropoffLat, Double dropoffLng) {
        Delivery d = new Delivery();
        d.setId(UUID.randomUUID());
        d.setPickupLat(pickupLat);
        d.setPickupLng(pickupLng);
        d.setDropoffLat(dropoffLat);
        d.setDropoffLng(dropoffLng);
        return d;
    }

    private static List<RouteBreadcrumbStore.Breadcrumb> path(double... latLng) {
        return pathWithSource("FIELD", latLng);
    }

    private static List<RouteBreadcrumbStore.Breadcrumb> pathWithSource(String source, double... latLng) {
        List<RouteBreadcrumbStore.Breadcrumb> out = new java.util.ArrayList<>();
        for (int i = 0; i < latLng.length; i += 2) {
            out.add(new RouteBreadcrumbStore.Breadcrumb(i * 10_000L, latLng[i], latLng[i + 1], source));
        }
        return out;
    }

    private static OsrmRouteClient.RouteGeometry route(List<OsrmRouteClient.GeoPoint> points) {
        return new OsrmRouteClient.RouteGeometry(points, ROUTE_M);
    }

    private static List<OsrmRouteClient.GeoPoint> straightRoute() {
        return List.of(new OsrmRouteClient.GeoPoint(LAT, LNG0), new OsrmRouteClient.GeoPoint(LAT, LNG1));
    }

    @Test
    @DisplayName("a path that follows the OSRM route is clear")
    void onRoutePathIsClear() {
        Delivery delivery = delivery(LAT, LNG0, LAT, LNG1);
        when(breadcrumbs.path(delivery.getId())).thenReturn(path(
                LAT, LNG0, LAT, -7.5967, LAT, -7.5933, LAT, LNG1));
        when(osrm.fetchRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(route(straightRoute())));

        DeliveryIntegrityService.Signal signal = service.evaluate(delivery);

        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal.state());
        assertTrue(signal.detail().contains("detour ratio"));
    }

    @Test
    @DisplayName("a fix far from the route raises the signal")
    void farOffRouteIsRaised() {
        Delivery delivery = delivery(LAT, LNG0, LAT, LNG1);
        when(breadcrumbs.path(delivery.getId())).thenReturn(path(
                LAT, LNG0, LAT, -7.5967, 33.51, -7.5967, LAT, LNG1));
        when(osrm.fetchRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(route(straightRoute())));

        DeliveryIntegrityService.Signal signal = service.evaluate(delivery);

        assertEquals(DeliveryIntegrityService.SignalState.RAISED, signal.state());
        assertTrue(signal.detail().contains("furthest fix"));
    }

    @Test
    @DisplayName("a doubled-back path raises on the detour ratio, not on distance")
    void detourRatioRaises() {
        Delivery delivery = delivery(LAT, LNG0, LAT, LNG1);
        when(breadcrumbs.path(delivery.getId())).thenReturn(path(
                LAT, LNG0, LAT, -7.5967, LAT, LNG1, LAT, -7.5967, LAT, LNG0));
        when(osrm.fetchRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(route(straightRoute())));

        DeliveryIntegrityService.Signal signal = service.evaluate(delivery);

        assertEquals(DeliveryIntegrityService.SignalState.RAISED, signal.state());
        assertTrue(signal.detail().contains("detour ratio"));
    }

    @Test
    @DisplayName("too little recorded movement is neutral, not clear and not raised")
    void tooLittleMovementIsNeutral() {
        Delivery delivery = delivery(LAT, LNG0, LAT, LNG1);
        when(breadcrumbs.path(delivery.getId())).thenReturn(path(
                LAT, LNG0, LAT + 0.00001, LNG0, LAT + 0.00002, LNG0));

        DeliveryIntegrityService.Signal signal = service.evaluate(delivery);

        assertEquals(DeliveryIntegrityService.SignalState.NEUTRAL, signal.state());
    }

    @Test
    @DisplayName("no breadcrumb trail is unavailable")
    void noBreadcrumbsIsUnavailable() {
        Delivery delivery = delivery(LAT, LNG0, LAT, LNG1);
        when(breadcrumbs.path(delivery.getId())).thenReturn(List.of());

        DeliveryIntegrityService.Signal signal = service.evaluate(delivery);

        assertEquals(DeliveryIntegrityService.SignalState.UNAVAILABLE, signal.state());
    }

    @Test
    @DisplayName("an unreadable breadcrumb trail is unavailable, not a clean bill of health")
    void redisUnreadableIsUnavailable() {
        Delivery delivery = delivery(LAT, LNG0, LAT, LNG1);
        when(breadcrumbs.path(delivery.getId())).thenReturn(null);

        DeliveryIntegrityService.Signal signal = service.evaluate(delivery);

        assertEquals(DeliveryIntegrityService.SignalState.UNAVAILABLE, signal.state());
    }

    @Test
    @DisplayName("simulated breadcrumbs are labelled provisional in the detail")
    void simulatedBreadcrumbsAreProvisional() {
        Delivery delivery = delivery(LAT, LNG0, LAT, LNG1);
        when(breadcrumbs.path(delivery.getId())).thenReturn(pathWithSource("SIMULATED",
                LAT, LNG0, LAT, -7.5967, LAT, -7.5933, LAT, LNG1));
        when(osrm.fetchRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(route(straightRoute())));

        DeliveryIntegrityService.Signal signal = service.evaluate(delivery);

        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal.state());
        assertTrue(signal.detail().contains("provisional: simulated GPS"));
    }

    @Test
    @DisplayName("OSRM being unreachable leaves the signal unavailable")
    void osrmUnavailableIsUnavailable() {
        Delivery delivery = delivery(LAT, LNG0, LAT, LNG1);
        when(breadcrumbs.path(delivery.getId())).thenReturn(path(
                LAT, LNG0, LAT, -7.5967, LAT, -7.5933, LAT, LNG1));
        when(osrm.fetchRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.empty());

        DeliveryIntegrityService.Signal signal = service.evaluate(delivery);

        assertEquals(DeliveryIntegrityService.SignalState.UNAVAILABLE, signal.state());
    }

    @Test
    @DisplayName("a missing dropoff coordinate leaves the signal unavailable")
    void missingDropoffIsUnavailable() {
        Delivery delivery = delivery(LAT, LNG0, null, null);
        when(breadcrumbs.path(delivery.getId())).thenReturn(path(
                LAT, LNG0, LAT, -7.5967, LAT, -7.5933, LAT, LNG1));

        DeliveryIntegrityService.Signal signal = service.evaluate(delivery);

        assertEquals(DeliveryIntegrityService.SignalState.UNAVAILABLE, signal.state());
    }

    @Test
    @DisplayName("a stored snapshot wins over the live trail, which has expired")
    void snapshotWinsAfterBreadcrumbsExpire() {
        Delivery delivery = delivery(LAT, LNG0, LAT, LNG1);
        RouteDeviationSnapshot saved = new RouteDeviationSnapshot();
        saved.setDeliveryId(delivery.getId());
        saved.setState("RAISED");
        saved.setDetail("Path 2700 m over 40 fixes vs OSRM route 928 m.");
        saved.setPathM(2700.0);
        saved.setRouteM(928.0);
        saved.setMaxDeviationM(1500.0);
        saved.setDetourRatio(2.91);
        saved.setFixCount(40);
        when(snapshots.findByDeliveryId(delivery.getId())).thenReturn(Optional.of(saved));
        // Even with the breadcrumb trail gone, the signal survives.
        when(breadcrumbs.path(delivery.getId())).thenReturn(List.of());

        DeliveryIntegrityService.Signal signal = service.signalFor(delivery);

        assertEquals(DeliveryIntegrityService.SignalState.RAISED, signal.state());
        assertTrue(signal.detail().startsWith("Recorded at completion: "));
        assertTrue(signal.detail().contains("2700 m over 40 fixes"));
    }

    @Test
    @DisplayName("completion stores the measured numbers for later")
    void snapshotStoresMeasuredNumbers() {
        Delivery delivery = delivery(LAT, LNG0, LAT, LNG1);
        when(breadcrumbs.path(delivery.getId())).thenReturn(path(
                LAT, LNG0, LAT, -7.5967, LAT, -7.5933, LAT, LNG1));
        when(osrm.fetchRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(Optional.of(route(straightRoute())));
        when(snapshots.findByDeliveryId(delivery.getId())).thenReturn(Optional.empty());
        when(snapshots.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.snapshot(delivery);

        org.mockito.ArgumentCaptor<RouteDeviationSnapshot> saved =
                org.mockito.ArgumentCaptor.forClass(RouteDeviationSnapshot.class);
        verify(snapshots).save(saved.capture());
        assertEquals(delivery.getId(), saved.getValue().getDeliveryId());
        assertEquals("CLEAR", saved.getValue().getState());
        assertEquals("FIELD", saved.getValue().getDataSource());
        assertTrue(saved.getValue().getPathM() > 0);
        assertTrue(saved.getValue().getRouteM() > 0);
        assertEquals(4, saved.getValue().getFixCount());
        assertTrue(saved.getValue().getDetail().contains("detour ratio"));
    }

    @Test
    @DisplayName("a completion with no comparable data stores nothing")
    void snapshotStoresNothingWhenUnavailable() {
        Delivery delivery = delivery(LAT, LNG0, null, null);
        when(breadcrumbs.path(delivery.getId())).thenReturn(path(
                LAT, LNG0, LAT, -7.5967, LAT, -7.5933, LAT, LNG1));

        service.snapshot(delivery);

        verify(snapshots, never()).save(any());
    }
}
