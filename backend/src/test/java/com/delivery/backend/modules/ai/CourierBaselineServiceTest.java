package com.delivery.backend.modules.ai;

import com.delivery.backend.modules.auth.Role;
import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.delivery.Delivery;
import com.delivery.backend.modules.delivery.DeliveryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CourierBaselineServiceTest {

    private DeliveryRepository deliveries;
    private RouteDeviationSnapshotRepository snapshots;
    private CourierBaselineService service;
    private User courier;
    private UUID currentId;
    private Delivery current;

    @BeforeEach
    void setUp() {
        deliveries = mock(DeliveryRepository.class);
        snapshots = mock(RouteDeviationSnapshotRepository.class);
        service = new CourierBaselineService(deliveries, snapshots);
        courier = new User("c@swift.com", "x", Role.LIVREUR);
        courier.setId(UUID.randomUUID());
        currentId = UUID.randomUUID();
        current = new Delivery("parcel", "p", "d", null);
        current.setId(currentId);
        current.setCourier(courier);
    }

    private Delivery priorDelivery() {
        Delivery d = new Delivery("old", "p", "d", null);
        d.setId(UUID.randomUUID());
        d.setCourier(courier);
        return d;
    }

    private static RouteDeviationSnapshot snapshot(UUID deliveryId, double detourRatio) {
        return snapshotWithSource(deliveryId, detourRatio, "FIELD");
    }

    private static RouteDeviationSnapshot snapshotWithSource(UUID deliveryId, double detourRatio, String source) {
        RouteDeviationSnapshot s = new RouteDeviationSnapshot();
        s.setDeliveryId(deliveryId);
        s.setDetourRatio(detourRatio);
        s.setState("CLEAR");
        s.setDataSource(source);
        return s;
    }

    private void stubPriorSnapshots(double... ratios) {
        List<Delivery> all = new ArrayList<>();
        all.add(current);
        List<RouteDeviationSnapshot> prior = new ArrayList<>();
        for (double ratio : ratios) {
            Delivery d = priorDelivery();
            all.add(d);
            prior.add(snapshot(d.getId(), ratio));
        }
        when(deliveries.findByCourierOrderByCreatedAtDesc(courier)).thenReturn(all);
        when(snapshots.findByDeliveryIdIn(anyList())).thenReturn(prior);
    }

    @Test
    @DisplayName("a run whose detour is 1.5x the courier's own median is raised")
    void raisesAboveOwnBaseline() {
        stubPriorSnapshots(1.0, 1.1, 0.9);
        when(snapshots.findByDeliveryId(currentId)).thenReturn(Optional.of(snapshot(currentId, 1.8)));

        DeliveryIntegrityService.Signal signal = service.evaluate(current);

        assertEquals("COURIER_BASELINE", signal.code());
        assertEquals(DeliveryIntegrityService.SignalState.RAISED, signal.state());
        assertTrue(signal.detail().contains("1.80x"));
        assertTrue(signal.detail().contains("3 real field runs"));
    }

    @Test
    @DisplayName("a run close to the courier's habit is clear")
    void clearNearOwnBaseline() {
        stubPriorSnapshots(1.0, 1.1, 0.9);
        when(snapshots.findByDeliveryId(currentId)).thenReturn(Optional.of(snapshot(currentId, 1.1)));

        DeliveryIntegrityService.Signal signal = service.evaluate(current);

        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal.state());
    }

    @Test
    @DisplayName("between 1.2x and 1.5x the run is neutral, not raised")
    void neutralBetweenThresholds() {
        stubPriorSnapshots(1.0, 1.0, 1.0);
        when(snapshots.findByDeliveryId(currentId)).thenReturn(Optional.of(snapshot(currentId, 1.35)));

        DeliveryIntegrityService.Signal signal = service.evaluate(current);

        assertEquals(DeliveryIntegrityService.SignalState.NEUTRAL, signal.state());
    }

    @Test
    @DisplayName("a high ratio that is normal for the courier is clear, not raised")
    void highHabitIsNotPunished() {
        stubPriorSnapshots(1.9, 2.0, 2.1);
        when(snapshots.findByDeliveryId(currentId)).thenReturn(Optional.of(snapshot(currentId, 2.05)));

        DeliveryIntegrityService.Signal signal = service.evaluate(current);

        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal.state(),
                "a courier whose normal detour is 2.0 must not be raised at 2.05");
    }

    @Test
    @DisplayName("fewer than three prior runs is neutral: not enough of a baseline")
    void notEnoughHistory() {
        stubPriorSnapshots(1.0, 1.1);

        DeliveryIntegrityService.Signal signal = service.evaluate(current);

        assertEquals(DeliveryIntegrityService.SignalState.NEUTRAL, signal.state());
        assertTrue(signal.detail().contains("Not enough real field history"));
    }

    @Test
    @DisplayName("a run with no snapshot yet is neutral; a delivery without courier is unavailable")
    void missingCurrentSnapshotAndCourier() {
        stubPriorSnapshots(1.0, 1.0, 1.0);
        when(snapshots.findByDeliveryId(currentId)).thenReturn(Optional.empty());
        assertEquals(DeliveryIntegrityService.SignalState.NEUTRAL, service.evaluate(current).state());

        Delivery orphan = new Delivery("x", "p", "d", null);
        orphan.setId(UUID.randomUUID());
        assertEquals(DeliveryIntegrityService.SignalState.UNAVAILABLE, service.evaluate(orphan).state());
    }

    @Test
    @DisplayName("simulated runs are never used as a field baseline; the signal stays provisional neutral")
    void simulatedRunsAreNotAFieldBaseline() {
        List<Delivery> all = new ArrayList<>();
        all.add(current);
        List<RouteDeviationSnapshot> prior = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Delivery d = priorDelivery();
            all.add(d);
            prior.add(snapshotWithSource(d.getId(), 1.0, "SIMULATED"));
        }
        when(deliveries.findByCourierOrderByCreatedAtDesc(courier)).thenReturn(all);
        when(snapshots.findByDeliveryIdIn(anyList())).thenReturn(prior);
        when(snapshots.findByDeliveryId(currentId))
                .thenReturn(Optional.of(snapshotWithSource(currentId, 2.0, "SIMULATED")));

        DeliveryIntegrityService.Signal signal = service.evaluate(current);

        assertEquals(DeliveryIntegrityService.SignalState.NEUTRAL, signal.state());
        assertTrue(signal.detail().contains("Not enough real field history"));
        assertTrue(signal.detail().contains("simulated/demo"));
    }

    @Test
    @DisplayName("a field baseline is not applied to a simulated current run")
    void fieldBaselineSkipsSimulatedCurrentRun() {
        stubPriorSnapshots(1.0, 1.0, 1.0);
        when(snapshots.findByDeliveryId(currentId))
                .thenReturn(Optional.of(snapshotWithSource(currentId, 2.0, "SIMULATED")));

        DeliveryIntegrityService.Signal signal = service.evaluate(current);

        assertEquals(DeliveryIntegrityService.SignalState.NEUTRAL, signal.state());
        assertTrue(signal.detail().contains("SIMULATED-sourced"));
    }

    @Test
    @DisplayName("median handles odd and even lists")
    void medianHandlesOddAndEven() {
        assertEquals(1.2, CourierBaselineService.median(List.of(1.5, 0.9, 1.2)), 1e-9);
        assertEquals(1.15, CourierBaselineService.median(List.of(1.5, 0.8, 1.2, 1.1)), 1e-9);
        assertEquals(0.0, CourierBaselineService.median(List.of()), 1e-9);
    }
}
