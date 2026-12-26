package com.delivery.backend.modules.ai;

import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.delivery.Delivery;
import com.delivery.backend.modules.delivery.DeliveryRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * Per-courier behavioural baseline (UEBA-lite) for route deviation.
 *
 * <p>Global thresholds judge every courier against the same rule. A courier
 * whose normal working route is simply longer should not be flagged forever,
 * and a courier whose own norm is already bad should not get a pass. This
 * signal compares the current run's detour ratio with the median of the
 * courier's own recorded runs:
 *
 * <ul>
 *   <li>{@code RAISED}: current ratio is at least 1.5x the courier's median and
 *       above 1.0 (this run is materially worse than their habit);</li>
 *   <li>{@code CLEAR}: current ratio is within 1.2x of their median;</li>
 *   <li>{@code NEUTRAL}: between the two, or not enough history;</li>
 *   <li>{@code UNAVAILABLE}: no courier, or no snapshot for this run yet.</li>
 * </ul>
 *
 * <p>Needs at least {@value #MIN_BASELINE_RUNS} prior route-deviation snapshots.
 * Until a real field pilot exists these snapshots come from demo/simulated
 * runs — the baseline is only as real as the runs behind it.
 */
@Service
public class CourierBaselineService {

    public static final int MIN_BASELINE_RUNS = 3;
    static final double RAISE_FACTOR = 1.5;
    static final double CLEAR_FACTOR = 1.2;

    private final DeliveryRepository deliveries;
    private final RouteDeviationSnapshotRepository snapshots;

    public CourierBaselineService(DeliveryRepository deliveries,
                                  RouteDeviationSnapshotRepository snapshots) {
        this.deliveries = deliveries;
        this.snapshots = snapshots;
    }

    public DeliveryIntegrityService.Signal evaluate(Delivery delivery) {
        UUID deliveryId = delivery.getId();
        User courier = delivery.getCourier();
        if (courier == null || courier.getId() == null) {
            return signal(DeliveryIntegrityService.SignalState.UNAVAILABLE, "No courier assigned.");
        }

        List<UUID> priorIds = new ArrayList<>();
        for (Delivery d : deliveries.findByCourierOrderByCreatedAtDesc(courier)) {
            if (d.getId() != null && !d.getId().equals(deliveryId)) {
                priorIds.add(d.getId());
            }
        }
        List<RouteDeviationSnapshot> prior = priorIds.isEmpty()
                ? List.of()
                : snapshots.findByDeliveryIdIn(priorIds);

        if (prior.size() < MIN_BASELINE_RUNS) {
            return signal(DeliveryIntegrityService.SignalState.NEUTRAL,
                    "Not enough route history (" + prior.size() + " prior runs; need "
                            + MIN_BASELINE_RUNS + ").");
        }

        Optional<RouteDeviationSnapshot> currentOpt = deliveryId == null
                ? Optional.empty()
                : snapshots.findByDeliveryId(deliveryId);
        if (currentOpt.isEmpty()) {
            return signal(DeliveryIntegrityService.SignalState.NEUTRAL,
                    "Baseline has " + prior.size() + " prior runs; no route-deviation snapshot for this run yet.");
        }

        double current = currentOpt.get().getDetourRatio();
        double median = median(prior.stream().map(RouteDeviationSnapshot::getDetourRatio).toList());
        if (median <= 0.0) {
            return signal(DeliveryIntegrityService.SignalState.NEUTRAL,
                    "Courier baseline detour ratio is not usable yet.");
        }

        double factor = current / median;
        DeliveryIntegrityService.SignalState state;
        if (factor >= RAISE_FACTOR && current > 1.0) {
            state = DeliveryIntegrityService.SignalState.RAISED;
        } else if (factor <= CLEAR_FACTOR) {
            state = DeliveryIntegrityService.SignalState.CLEAR;
        } else {
            state = DeliveryIntegrityService.SignalState.NEUTRAL;
        }
        String detail = String.format(Locale.ROOT,
                "Detour ratio %.2f this run vs courier median %.2f over %d prior runs (%.2fx).",
                current, median, prior.size(), factor);
        return signal(state, detail);
    }

    private static DeliveryIntegrityService.Signal signal(
            DeliveryIntegrityService.SignalState state, String detail) {
        return new DeliveryIntegrityService.Signal(
                "COURIER_BASELINE", "Courier baseline (UEBA)", state, detail);
    }

    static double median(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return 0.0;
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2)
                : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }
}
