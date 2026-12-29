package com.delivery.backend.modules.ai;

import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.delivery.Delivery;
import com.delivery.backend.modules.delivery.DeliveryRepository;
import com.delivery.backend.modules.delivery.DeliveryService;
import com.delivery.backend.modules.delivery.DeliveryStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeliveryIntegrityServiceTest {

    private DeliveryRepository deliveries;
    private DeliveryService deliveryService;
    private FraudTrailStore trailStore;
    private TrajectoryReviewRepository reviews;
    private RouteDeviationService routeDeviation;
    private CourierBaselineService courierBaseline;
    private DeliveryIntegrityService service;

    @BeforeEach
    void setUp() {
        deliveries = mock(DeliveryRepository.class);
        deliveryService = mock(DeliveryService.class);
        trailStore = mock(FraudTrailStore.class);
        reviews = mock(TrajectoryReviewRepository.class);
        routeDeviation = mock(RouteDeviationService.class);
        courierBaseline = mock(CourierBaselineService.class);
        // Default: no breadcrumb trail, so route deviation is unavailable and the
        // existing assertions about the other six signals stay intact.
        when(routeDeviation.signalFor(any(Delivery.class))).thenReturn(
                new DeliveryIntegrityService.Signal("ROUTE_DEVIATION", "Route deviation",
                        DeliveryIntegrityService.SignalState.UNAVAILABLE, "stub"));
        when(courierBaseline.evaluate(any(Delivery.class))).thenReturn(
                new DeliveryIntegrityService.Signal("COURIER_BASELINE", "Courier baseline (UEBA)",
                        DeliveryIntegrityService.SignalState.UNAVAILABLE, "stub"));
        service = new DeliveryIntegrityService(deliveries, deliveryService, trailStore, reviews,
                routeDeviation, courierBaseline);
    }

    private static FraudTrailStore.Trail trail(UUID deliveryId, boolean flagged) {
        List<FraudTrailStore.Point> points = flagged
                ? List.of(
                        new FraudTrailStore.Point(1_000L, 0.80, true, 7.0, 0.0, 900.0, 0.775),
                        new FraudTrailStore.Point(2_000L, 0.82, true, 7.0, 0.0, 850.0, 0.775),
                        new FraudTrailStore.Point(3_000L, 0.99, true, 7.0, 0.0, 800.0, 0.775))
                : List.of(
                        new FraudTrailStore.Point(1_000L, 0.10, false, 7.0, 0.0, 900.0, 0.775));
        return new FraudTrailStore.Trail(
                deliveryId, flagged ? 3 : 0, points.size(),
                flagged ? 0.99 : 0.10, flagged ? 0.99 : 0.10, 3_000L, 0.775, points);
    }

    private static DeliveryService.DeliveryProofView proof(boolean verified, boolean verifiable) {
        return new DeliveryService.DeliveryProofView(
                verified, verifiable, LocalDateTime.now(),
                33.5, -7.6, 10.0, "hash", "prev");
    }

    private static DeliveryIntegrityService.Signal signal(
            DeliveryIntegrityService.IntegrityCase result, String code) {
        return result.signals().stream()
                .filter(s -> s.code().equals(code))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing signal " + code));
    }

    @Test
    @DisplayName("multi-stop rounds mark single-target trajectory and route-deviation signals unavailable")
    void multiStopRoundSuppressesSingleTargetSignals() {
        UUID deliveryId = UUID.randomUUID();
        User courier = mock(User.class);
        when(courier.getId()).thenReturn(UUID.randomUUID());

        Delivery live = new Delivery();
        live.setId(deliveryId);
        live.setStatus(DeliveryStatus.IN_TRANSIT);
        live.setCourier(courier);

        Delivery other = new Delivery();
        other.setId(UUID.randomUUID());
        other.setStatus(DeliveryStatus.IN_TRANSIT);
        other.setCourier(courier);

        when(deliveries.findById(deliveryId)).thenReturn(Optional.of(live));
        when(deliveries.findByCourierOrderByCreatedAtDesc(courier)).thenReturn(List.of(live, other));
        when(trailStore.trail(deliveryId)).thenReturn(trail(deliveryId, true));

        DeliveryIntegrityService.IntegrityCase result = service.caseFor(deliveryId).orElseThrow();

        assertEquals(DeliveryIntegrityService.SignalState.UNAVAILABLE,
                signal(result, "TRAJECTORY_ANOMALY").state());
        assertTrue(signal(result, "TRAJECTORY_ANOMALY").detail().contains("multi-stop"));
        assertEquals(DeliveryIntegrityService.SignalState.UNAVAILABLE,
                signal(result, "ROUTE_DEVIATION").state());
        assertTrue(signal(result, "ROUTE_DEVIATION").detail().contains("multi-stop"));
    }

    @Test
    @DisplayName("independent signals corroborate a flagged, far-sealed, badly rated, repeat courier")
    void raisesIndependentSignalsAlongsideFlaggedTrajectory() {
        UUID deliveryId = UUID.randomUUID();
        User courier = mock(User.class);
        when(courier.getId()).thenReturn(UUID.randomUUID());

        Delivery delivery = new Delivery();
        delivery.setId(deliveryId);
        delivery.setStatus(DeliveryStatus.DELIVERED);
        delivery.setProofHash("hash");
        delivery.setProofDistanceM(1400.0);
        delivery.setCodeVerified(true);
        delivery.setRating(1);
        delivery.setReviewComment("  parcel never arrived  ");
        delivery.setCourier(courier);
        when(deliveries.findById(deliveryId)).thenReturn(Optional.of(delivery));

        when(trailStore.trail(deliveryId)).thenReturn(trail(deliveryId, true));
        when(deliveryService.getProof(deliveryId)).thenReturn(proof(true, true));

        Delivery other = new Delivery();
        other.setId(UUID.randomUUID());
        when(deliveries.findByCourierOrderByCreatedAtDesc(courier)).thenReturn(List.of(delivery, other));
        when(reviews.countByDeliveryIdInAndDecision(List.of(other.getId()), ReviewDecision.CONFIRMED))
                .thenReturn(1L);
        when(reviews.countByDeliveryIdInAndDecision(List.of(other.getId()), ReviewDecision.DISMISSED))
                .thenReturn(0L);

        DeliveryIntegrityService.IntegrityCase result = service.caseFor(deliveryId).orElseThrow();

        assertEquals(4, result.raisedCount());
        assertEquals(6, result.availableCount());
        assertTrue(result.raised().containsAll(List.of(
                "TRAJECTORY_ANOMALY", "COMPLETION_DISTANCE", "CUSTOMER_RATING", "COURIER_HISTORY")));
        assertEquals(DeliveryIntegrityService.SignalState.RAISED,
                signal(result, "TRAJECTORY_ANOMALY").state());
        assertTrue(signal(result, "COMPLETION_DISTANCE").detail().contains("1400 m"));
        assertTrue(signal(result, "COMPLETION_DISTANCE").detail().contains("beyond the 500 m"));
        assertTrue(signal(result, "CUSTOMER_RATING").detail().contains("rated 1/5"));
        assertTrue(signal(result, "CUSTOMER_RATING").detail().contains("parcel never arrived"));
        assertTrue(signal(result, "COURIER_HISTORY").detail().contains("1 confirmed prior"));
        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal(result, "HANDOVER_CODE").state());
        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal(result, "PROOF_SEAL").state());
    }

    @Test
    @DisplayName("a clean, sealed, well-rated delivery with only dismissed history raises nothing")
    void cleanDeliveryRaisesNothing() {
        UUID deliveryId = UUID.randomUUID();
        User courier = mock(User.class);
        when(courier.getId()).thenReturn(UUID.randomUUID());

        Delivery delivery = new Delivery();
        delivery.setId(deliveryId);
        delivery.setStatus(DeliveryStatus.DELIVERED);
        delivery.setProofHash("hash");
        delivery.setProofDistanceM(12.0);
        delivery.setCodeVerified(false);
        delivery.setRating(5);
        delivery.setCourier(courier);
        when(deliveries.findById(deliveryId)).thenReturn(Optional.of(delivery));

        when(trailStore.trail(deliveryId)).thenReturn(trail(deliveryId, false));
        when(deliveryService.getProof(deliveryId)).thenReturn(proof(true, true));

        Delivery other = new Delivery();
        other.setId(UUID.randomUUID());
        when(deliveries.findByCourierOrderByCreatedAtDesc(courier)).thenReturn(List.of(delivery, other));
        when(reviews.countByDeliveryIdInAndDecision(List.of(other.getId()), ReviewDecision.CONFIRMED))
                .thenReturn(0L);
        when(reviews.countByDeliveryIdInAndDecision(List.of(other.getId()), ReviewDecision.DISMISSED))
                .thenReturn(2L);

        DeliveryIntegrityService.IntegrityCase result = service.caseFor(deliveryId).orElseThrow();

        assertEquals(0, result.raisedCount());
        assertEquals(6, result.availableCount());
        assertTrue(result.raised().isEmpty());
        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal(result, "TRAJECTORY_ANOMALY").state());
        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal(result, "COMPLETION_DISTANCE").state());
        assertEquals(DeliveryIntegrityService.SignalState.NEUTRAL, signal(result, "HANDOVER_CODE").state());
        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal(result, "PROOF_SEAL").state());
        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal(result, "CUSTOMER_RATING").state());
        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal(result, "COURIER_HISTORY").state());
    }

    @Test
    @DisplayName("an unscored, unsealed, unrated pending delivery reports everything unavailable")
    void unscoredUnsealedDeliveryReportsUnavailable() {
        UUID deliveryId = UUID.randomUUID();
        Delivery delivery = new Delivery();
        delivery.setId(deliveryId);
        delivery.setStatus(DeliveryStatus.PENDING);
        when(deliveries.findById(deliveryId)).thenReturn(Optional.of(delivery));
        when(trailStore.trail(deliveryId)).thenReturn(null);

        DeliveryIntegrityService.IntegrityCase result = service.caseFor(deliveryId).orElseThrow();

        assertEquals(0, result.raisedCount());
        assertEquals(0, result.availableCount());
        assertTrue(result.signals().stream().allMatch(
                s -> s.state() == DeliveryIntegrityService.SignalState.UNAVAILABLE));
    }

    @Test
    @DisplayName("a delivery marked DELIVERED with no sealed proof is raised, not silently ignored")
    void deliveredWithoutSealIsRaised() {
        UUID deliveryId = UUID.randomUUID();
        Delivery delivery = new Delivery();
        delivery.setId(deliveryId);
        delivery.setStatus(DeliveryStatus.DELIVERED);
        when(deliveries.findById(deliveryId)).thenReturn(Optional.of(delivery));
        when(trailStore.trail(deliveryId)).thenReturn(null);

        DeliveryIntegrityService.IntegrityCase result = service.caseFor(deliveryId).orElseThrow();

        assertEquals(DeliveryIntegrityService.SignalState.RAISED, signal(result, "PROOF_SEAL").state());
        assertTrue(signal(result, "PROOF_SEAL").detail().contains("no sealed proof"));
        assertEquals(1, result.raisedCount());
    }

    @Test
    @DisplayName("an unverifiable seal is neutral, not an accusation")
    void unverifiableSealIsNeutral() {
        UUID deliveryId = UUID.randomUUID();
        Delivery delivery = new Delivery();
        delivery.setId(deliveryId);
        delivery.setStatus(DeliveryStatus.DELIVERED);
        delivery.setProofHash("hash");
        delivery.setProofDistanceM(null);
        delivery.setCodeVerified(true);
        when(deliveries.findById(deliveryId)).thenReturn(Optional.of(delivery));
        when(trailStore.trail(deliveryId)).thenReturn(null);
        when(deliveryService.getProof(deliveryId)).thenReturn(proof(false, false));

        DeliveryIntegrityService.IntegrityCase result = service.caseFor(deliveryId).orElseThrow();

        assertEquals(DeliveryIntegrityService.SignalState.NEUTRAL, signal(result, "PROOF_SEAL").state());
        assertEquals(DeliveryIntegrityService.SignalState.CLEAR, signal(result, "HANDOVER_CODE").state());
        assertEquals(DeliveryIntegrityService.SignalState.UNAVAILABLE, signal(result, "COMPLETION_DISTANCE").state());
        assertFalse(result.raised().contains("PROOF_SEAL"));
        assertEquals(0, result.raisedCount());
    }

    @Test
    @DisplayName("a tampered seal is raised")
    void tamperedSealIsRaised() {
        UUID deliveryId = UUID.randomUUID();
        Delivery delivery = new Delivery();
        delivery.setId(deliveryId);
        delivery.setStatus(DeliveryStatus.DELIVERED);
        delivery.setProofHash("hash");
        delivery.setProofDistanceM(20.0);
        when(deliveries.findById(deliveryId)).thenReturn(Optional.of(delivery));
        when(trailStore.trail(deliveryId)).thenReturn(null);
        when(deliveryService.getProof(deliveryId)).thenReturn(proof(false, true));

        DeliveryIntegrityService.IntegrityCase result = service.caseFor(deliveryId).orElseThrow();

        assertEquals(DeliveryIntegrityService.SignalState.RAISED, signal(result, "PROOF_SEAL").state());
    }

    @Test
    @DisplayName("a very long customer comment is truncated in the signal detail")
    void longCommentIsTruncated() {
        UUID deliveryId = UUID.randomUUID();
        Delivery delivery = new Delivery();
        delivery.setId(deliveryId);
        delivery.setStatus(DeliveryStatus.DELIVERED);
        delivery.setProofHash("hash");
        delivery.setProofDistanceM(20.0);
        delivery.setCodeVerified(false);
        delivery.setRating(2);
        delivery.setReviewComment("x".repeat(400));
        when(deliveries.findById(deliveryId)).thenReturn(Optional.of(delivery));
        when(trailStore.trail(deliveryId)).thenReturn(null);
        when(deliveryService.getProof(deliveryId)).thenReturn(proof(true, true));

        String detail = signal(service.caseFor(deliveryId).orElseThrow(), "CUSTOMER_RATING").detail();

        assertTrue(detail.contains("…\""), "truncated comment should end with an ellipsis");
        assertTrue(detail.length() < 220, "detail must stay readable, was " + detail.length());
    }

    @Test
    @DisplayName("an unknown delivery has no case")
    void unknownDeliveryIsEmpty() {
        UUID deliveryId = UUID.randomUUID();
        when(deliveries.findById(deliveryId)).thenReturn(Optional.empty());
        assertTrue(service.caseFor(deliveryId).isEmpty());
    }

    @Test
    @DisplayName("route deviation is included as the seventh signal")
    void includesRouteDeviationSignal() {
        UUID deliveryId = UUID.randomUUID();
        Delivery delivery = new Delivery();
        delivery.setId(deliveryId);
        delivery.setStatus(DeliveryStatus.PENDING);
        when(deliveries.findById(deliveryId)).thenReturn(Optional.of(delivery));
        when(trailStore.trail(deliveryId)).thenReturn(null);
        when(routeDeviation.signalFor(delivery)).thenReturn(new DeliveryIntegrityService.Signal(
                "ROUTE_DEVIATION", "Route deviation",
                DeliveryIntegrityService.SignalState.RAISED, "furthest fix 950 m from the route"));

        DeliveryIntegrityService.IntegrityCase result = service.caseFor(deliveryId).orElseThrow();

        assertTrue(result.raised().contains("ROUTE_DEVIATION"));
        assertEquals(1, result.raisedCount());
        assertEquals(1, result.availableCount());
        assertTrue(result.signals().stream().anyMatch(s -> s.code().equals("ROUTE_DEVIATION")));
    }
}
