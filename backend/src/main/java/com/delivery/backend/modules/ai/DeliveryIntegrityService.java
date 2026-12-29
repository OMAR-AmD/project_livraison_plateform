package com.delivery.backend.modules.ai;

import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.delivery.Delivery;
import com.delivery.backend.modules.delivery.DeliveryProofService;
import com.delivery.backend.modules.delivery.DeliveryRepository;
import com.delivery.backend.modules.delivery.DeliveryService;
import com.delivery.backend.modules.delivery.DeliveryStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Rule-based evidence panel for one delivery: what the platform recorded
 * independently of the movement model.
 *
 * <p>This is deliberately not another score. Each signal is a fact with one of
 * four states ({@code RAISED}, {@code CLEAR}, {@code NEUTRAL}, {@code UNAVAILABLE})
 * and a sentence explaining it, so an admin can see whether the trajectory
 * anomaly is corroborated by something else the platform actually knows:
 * completion distance beyond the proximity limit, handover-code use, proof-seal
 * integrity, customer rating and the courier's prior review history.
 */
@Service
public class DeliveryIntegrityService {

    public enum SignalState { RAISED, CLEAR, NEUTRAL, UNAVAILABLE }

    public record Signal(String code, String label, SignalState state, String detail) {
    }

    public record IntegrityCase(UUID deliveryId, List<Signal> signals,
                                List<String> raised, int raisedCount, int availableCount) {
    }

    private static final int LOW_RATING_MAX = 2;
    private static final int MAX_COMMENT_CHARS = 140;
    private static final String MULTI_STOP_NOTE =
            "Courier has another delivery on tour (IN_TRANSIT/ARRIVED — multi-stop round); "
                    + "single-target trajectory signals are not validated for multi-stop itineraries "
                    + "(known v2 limitation).";

    private final DeliveryRepository deliveries;
    private final DeliveryService deliveryService;
    private final FraudTrailStore trailStore;
    private final TrajectoryReviewRepository reviews;
    private final RouteDeviationService routeDeviation;
    private final CourierBaselineService courierBaseline;

    public DeliveryIntegrityService(DeliveryRepository deliveries,
                                    DeliveryService deliveryService,
                                    FraudTrailStore trailStore,
                                    TrajectoryReviewRepository reviews,
                                    RouteDeviationService routeDeviation,
                                    CourierBaselineService courierBaseline) {
        this.deliveries = deliveries;
        this.deliveryService = deliveryService;
        this.trailStore = trailStore;
        this.reviews = reviews;
        this.routeDeviation = routeDeviation;
        this.courierBaseline = courierBaseline;
    }

    @Transactional(readOnly = true)
    public Optional<IntegrityCase> caseFor(UUID deliveryId) {
        Delivery delivery = deliveries.findById(deliveryId).orElse(null);
        if (delivery == null) {
            return Optional.empty();
        }

        boolean multiStop = hasConcurrentActiveDeliveries(delivery);
        List<Signal> signals = new ArrayList<>();
        signals.add(trajectorySignal(deliveryId, multiStop));
        signals.add(routeDeviationSignal(delivery, multiStop));
        signals.add(completionDistanceSignal(delivery));
        signals.add(handoverSignal(delivery));
        signals.add(proofSealSignal(delivery));
        signals.add(ratingSignal(delivery));
        signals.add(courierHistorySignal(delivery));
        signals.add(courierBaseline.evaluate(delivery));

        List<String> raised = signals.stream()
                .filter(signal -> signal.state() == SignalState.RAISED)
                .map(Signal::code)
                .toList();
        int available = (int) signals.stream()
                .filter(signal -> signal.state() != SignalState.UNAVAILABLE)
                .count();
        return Optional.of(new IntegrityCase(deliveryId, signals, raised, raised.size(), available));
    }

    private Signal trajectorySignal(UUID deliveryId, boolean multiStop) {
        if (multiStop) {
            return new Signal("TRAJECTORY_ANOMALY", "Trajectory anomaly", SignalState.UNAVAILABLE,
                    MULTI_STOP_NOTE);
        }
        FraudTrailStore.Trail trail = trailStore.trail(deliveryId);
        if (trail == null) {
            return new Signal("TRAJECTORY_ANOMALY", "Trajectory anomaly", SignalState.UNAVAILABLE,
                    "No score trail in memory (never scored, or expired after 6 h).");
        }
        boolean flagged = trail.flagged();
        String detail = "Run rule " + (flagged ? "fired" : "did not fire") + ": "
                + trail.flaggedFixes() + " of " + trail.totalFixes()
                + " fixes above threshold, peak " + Math.round(trail.peakScore() * 100)
                + "% (threshold " + Math.round(trail.threshold() * 100) + "%).";
        return new Signal("TRAJECTORY_ANOMALY", "Trajectory anomaly",
                flagged ? SignalState.RAISED : SignalState.CLEAR, detail);
    }

    private Signal routeDeviationSignal(Delivery delivery, boolean multiStop) {
        if (multiStop) {
            return new Signal("ROUTE_DEVIATION", "Route deviation", SignalState.UNAVAILABLE,
                    MULTI_STOP_NOTE);
        }
        return routeDeviation.signalFor(delivery);
    }

    /**
     * True while this delivery is still live and the courier has another
     * delivery on tour (IN_TRANSIT/ARRIVED). Merely ASSIGNED planned stops do
     * not trigger the guard. Terminal deliveries are not hidden retroactively:
     * their recorded snapshot stays visible.
     */
    private boolean hasConcurrentActiveDeliveries(Delivery delivery) {
        if (delivery == null || delivery.getId() == null || delivery.getCourier() == null) {
            return false;
        }
        DeliveryStatus status = delivery.getStatus();
        if (status != DeliveryStatus.IN_TRANSIT && status != DeliveryStatus.ARRIVED) {
            return false;
        }
        List<Delivery> round = deliveries.findByCourierOrderByCreatedAtDesc(delivery.getCourier());
        if (round == null) {
            return false;
        }
        return round.stream()
                .filter(other -> other != null && other.getId() != null
                        && !delivery.getId().equals(other.getId()))
                .anyMatch(other -> other.getStatus() == DeliveryStatus.IN_TRANSIT
                        || other.getStatus() == DeliveryStatus.ARRIVED);
    }

    private Signal completionDistanceSignal(Delivery delivery) {
        if (delivery.getProofHash() == null) {
            return new Signal("COMPLETION_DISTANCE", "Completion distance", SignalState.UNAVAILABLE,
                    "No sealed completion yet.");
        }
        Double distance = delivery.getProofDistanceM();
        if (distance == null) {
            String why = delivery.isCodeVerified()
                    ? "No GPS completion distance recorded (handover-code seal without a position claim)."
                    : "No GPS completion distance recorded.";
            return new Signal("COMPLETION_DISTANCE", "Completion distance", SignalState.UNAVAILABLE, why);
        }
        long rounded = Math.round(distance);
        long limit = Math.round(DeliveryProofService.MAX_DELIVERY_DISTANCE_M);
        if (distance > DeliveryProofService.MAX_DELIVERY_DISTANCE_M) {
            return new Signal("COMPLETION_DISTANCE", "Completion distance", SignalState.RAISED,
                    "Completed " + rounded + " m from the dropoff, beyond the " + limit
                            + " m proximity limit (only possible with a verified handover code).");
        }
        return new Signal("COMPLETION_DISTANCE", "Completion distance", SignalState.CLEAR,
                "Completed " + rounded + " m from the dropoff (within the " + limit
                        + " m proximity limit).");
    }

    private Signal handoverSignal(Delivery delivery) {
        if (delivery.getProofHash() == null) {
            return new Signal("HANDOVER_CODE", "Handover code", SignalState.UNAVAILABLE,
                    "Not sealed yet.");
        }
        if (delivery.isCodeVerified()) {
            return new Signal("HANDOVER_CODE", "Handover code", SignalState.CLEAR,
                    "Handover code verified at delivery.");
        }
        return new Signal("HANDOVER_CODE", "Handover code", SignalState.NEUTRAL,
                "No handover code used; delivery sealed under the proximity rule.");
    }

    private Signal proofSealSignal(Delivery delivery) {
        if (delivery.getProofHash() == null) {
            if (delivery.getStatus() == DeliveryStatus.DELIVERED) {
                return new Signal("PROOF_SEAL", "Proof seal", SignalState.RAISED,
                        "Marked DELIVERED with no sealed proof on record.");
            }
            return new Signal("PROOF_SEAL", "Proof seal", SignalState.UNAVAILABLE,
                    "Not sealed yet.");
        }
        DeliveryService.DeliveryProofView proof = deliveryService.getProof(delivery.getId());
        if (proof == null) {
            return new Signal("PROOF_SEAL", "Proof seal", SignalState.UNAVAILABLE,
                    "Proof could not be read.");
        }
        if (!proof.verifiable()) {
            return new Signal("PROOF_SEAL", "Proof seal", SignalState.NEUTRAL,
                    "Seal not verifiable (courier unassigned after sealing).");
        }
        if (proof.verified()) {
            return new Signal("PROOF_SEAL", "Proof seal", SignalState.CLEAR,
                    "Proof seal matches the sealed delivery fields.");
        }
        return new Signal("PROOF_SEAL", "Proof seal", SignalState.RAISED,
                "Proof seal does not match the sealed delivery fields (tampered, or the signing key changed).");
    }

    private Signal ratingSignal(Delivery delivery) {
        Integer rating = delivery.getRating();
        if (rating == null) {
            return new Signal("CUSTOMER_RATING", "Customer rating", SignalState.UNAVAILABLE,
                    "No customer rating yet.");
        }
        String comment = trimmedComment(delivery.getReviewComment());
        String suffix = comment == null ? "" : " Comment: \"" + comment + "\".";
        if (rating <= LOW_RATING_MAX) {
            return new Signal("CUSTOMER_RATING", "Customer rating", SignalState.RAISED,
                    "Customer rated " + rating + "/5." + suffix);
        }
        if (rating == 3) {
            return new Signal("CUSTOMER_RATING", "Customer rating", SignalState.NEUTRAL,
                    "Customer rated 3/5." + suffix);
        }
        return new Signal("CUSTOMER_RATING", "Customer rating", SignalState.CLEAR,
                "Customer rated " + rating + "/5." + suffix);
    }

    private static String trimmedComment(String raw) {
        if (raw == null) {
            return null;
        }
        String clean = raw.strip();
        if (clean.isEmpty()) {
            return null;
        }
        if (clean.length() <= MAX_COMMENT_CHARS) {
            return clean;
        }
        return clean.substring(0, MAX_COMMENT_CHARS - 1) + "…";
    }

    private Signal courierHistorySignal(Delivery delivery) {
        User courier = delivery.getCourier();
        if (courier == null || courier.getId() == null) {
            return new Signal("COURIER_HISTORY", "Courier history", SignalState.UNAVAILABLE,
                    "No courier assigned.");
        }

        List<UUID> priorIds = deliveries.findByCourierOrderByCreatedAtDesc(courier).stream()
                .map(Delivery::getId)
                .filter(id -> !id.equals(delivery.getId()))
                .toList();
        long confirmed = 0;
        long dismissed = 0;
        if (!priorIds.isEmpty()) {
            confirmed = reviews.countByDeliveryIdInAndDecision(priorIds, ReviewDecision.CONFIRMED);
            dismissed = reviews.countByDeliveryIdInAndDecision(priorIds, ReviewDecision.DISMISSED);
        }

        if (confirmed > 0) {
            String extra = dismissed > 0 ? " and " + dismissed + " dismissed." : ".";
            return new Signal("COURIER_HISTORY", "Courier history", SignalState.RAISED,
                    "Courier has " + confirmed + " confirmed prior anomaly review(s)" + extra);
        }
        if (dismissed > 0) {
            return new Signal("COURIER_HISTORY", "Courier history", SignalState.CLEAR,
                    "No confirmed prior anomalies; " + dismissed + " prior review(s) dismissed.");
        }
        return new Signal("COURIER_HISTORY", "Courier history", SignalState.NEUTRAL,
                "No prior admin reviews for this courier.");
    }
}
