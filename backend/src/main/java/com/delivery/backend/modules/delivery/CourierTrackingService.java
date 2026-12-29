package com.delivery.backend.modules.delivery;

import com.delivery.backend.modules.ai.FraudTrailStore;
import com.delivery.backend.modules.ai.RouteBreadcrumbStore;
import com.delivery.backend.modules.ai.TrajectoryFraudService;
import com.delivery.backend.modules.auth.Role;
import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.auth.UserRepository;
import com.delivery.backend.modules.delivery.dto.LocationUpdateRequest;
import com.delivery.backend.modules.notification.NotificationService;
import com.delivery.backend.modules.telemetry.GpsTimeSeriesStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Live GPS tracking path, extracted from {@code DeliveryService} so the order
 * lifecycle and the high-frequency position path can evolve (and be tested)
 * independently.
 *
 * <p>Pipeline for one fix: validate courier assignment + IN_TRANSIT/ARRIVED
 * status, write the short-lived latest position in Redis (read back by the
 * REST polling endpoints), append the coordinate breadcrumb for route
 * deviation, score with the in-process trajectory model (persisting the score
 * trail and admin-only alerts), then record the fix in InfluxDB when enabled.
 * Each side channel is best-effort; losing a coordinate/alert must not lose
 * the latest position.
 *
 * <p><b>Multi-stop guard (P0, Dec 2026):</b> the v2 model and route-deviation
 * signal assume a single target (this delivery's drop-off / direct pickup to
 * drop-off route). A courier on tour with another delivery (IN_TRANSIT or
 * ARRIVED — merely ASSIGNED planned stops do not count) must not be scored
 * against one target. While that is true, only the live position is stored
 * (no breadcrumb, no score, no alert). The admin integrity panel explains why
 * those signals are unavailable.
 */
@Service
public class CourierTrackingService {

    private static final Logger log = LoggerFactory.getLogger(CourierTrackingService.class);

    private final DeliveryRepository deliveryRepository;
    private final NotificationService notificationService;
    private final RedisTemplate<String, String> redisTemplate;
    private final ObjectMapper objectMapper;
    private final TrajectoryFraudService trajectoryFraudService;
    private final FraudTrailStore fraudTrailStore;
    private final RouteBreadcrumbStore routeBreadcrumbStore;
    private final GpsTimeSeriesStore gpsTimeSeriesStore;
    private final UserRepository userRepository;

    public CourierTrackingService(
            DeliveryRepository deliveryRepository,
            NotificationService notificationService,
            RedisTemplate<String, String> redisTemplate,
            ObjectMapper objectMapper,
            TrajectoryFraudService trajectoryFraudService,
            FraudTrailStore fraudTrailStore,
            RouteBreadcrumbStore routeBreadcrumbStore,
            GpsTimeSeriesStore gpsTimeSeriesStore,
            UserRepository userRepository) {
        this.deliveryRepository = deliveryRepository;
        this.notificationService = notificationService;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.trajectoryFraudService = trajectoryFraudService;
        this.fraudTrailStore = fraudTrailStore;
        this.routeBreadcrumbStore = routeBreadcrumbStore;
        this.gpsTimeSeriesStore = gpsTimeSeriesStore;
        this.userRepository = userRepository;
    }

    public TrajectoryFraudService.Verdict updateCourierLocation(UUID deliveryId, Double latitude, Double longitude, User courier) {
        return updateCourierLocation(deliveryId, latitude, longitude, courier, "API");
    }

    /**
     * Same path with an explicit transport source (API, SIMULATED, MQTT) so the
     * GPS time-series store can tag where a fix came from.
     */
    public TrajectoryFraudService.Verdict updateCourierLocation(UUID deliveryId, Double latitude, Double longitude, User courier, String source) {
        Delivery delivery = deliveryRepository.findById(deliveryId)
                .orElseThrow(() -> new IllegalArgumentException("Delivery not found"));

        if (delivery.getCourier() == null || !delivery.getCourier().getId().equals(courier.getId())) {
            throw new IllegalArgumentException("You are not assigned to this delivery");
        }

        if (delivery.getStatus() != DeliveryStatus.IN_TRANSIT
                && delivery.getStatus() != DeliveryStatus.ARRIVED) {
            throw new IllegalArgumentException(
                    "Delivery must be IN_TRANSIT or ARRIVED to update location");
        }

        boolean concurrentRound = hasConcurrentActiveDelivery(delivery);

        try {
            String json = objectMapper.writeValueAsString(new LocationUpdateRequest(latitude, longitude));
            redisTemplate.opsForValue().set("livreur:position:" + deliveryId, json, 30, TimeUnit.SECONDS);
        } catch (Exception e) {
            e.printStackTrace();
        }

        // Keep the coordinate breadcrumb (lat/lng/at) for the route-deviation
        // signal. Skipped during a multi-stop round because the direct
        // pickup-to-drop-off route is not the itinerary the courier is driving.
        if (!concurrentRound && routeBreadcrumbStore != null && latitude != null && longitude != null) {
            routeBreadcrumbStore.record(deliveryId, latitude, longitude, System.currentTimeMillis(), source);
        }

        // Multi-stop guard: single-target scoring would compare an honest
        // interleaved round against one order's drop-off and create false
        // anomalies. Live position is still stored above for tracking.
        if (concurrentRound) {
            return null;
        }

        // AI fraud detection. Runs after the latest position is stored so a
        // detection problem can never block a courier's broadcast -- losing a
        // coordinate is a worse failure than losing an alert, and the two must
        // not share a fate. The verdict is returned so the controller can
        // persist the exact features that were scored for the opt-in field
        // dataset (#5a).
        TrajectoryFraudService.Verdict verdict = null;
        try {
            verdict = scoreForFraud(delivery, latitude, longitude, courier);
        } catch (Exception e) {
            log.warn("fraud scoring failed for delivery {}: {}", deliveryId, e.toString());
        }
        if (gpsTimeSeriesStore != null && verdict != null && courier != null) {
            gpsTimeSeriesStore.record(deliveryId, courier.getId(), source,
                    latitude, longitude, verdict.speedMps(), verdict.score(), verdict.fraud());
        }
        return verdict;
    }

    /**
     * Scores one position update and raises an alert when the model says the
     * movement is not physically plausible.
     *
     * <p>Kept separate from {@link #updateCourierLocation} so the caller can
     * decide what a detection failure costs. It must not be allowed to cost a
     * courier their coordinates.
     */
    private TrajectoryFraudService.Verdict scoreForFraud(Delivery delivery, Double latitude, Double longitude, User courier) {
        if (latitude == null || longitude == null
                || delivery.getDropoffLat() == null || delivery.getDropoffLng() == null) {
            return null;
        }

        TrajectoryFraudService.Verdict verdict = trajectoryFraudService.evaluate(
                delivery.getId(),
                latitude, longitude,
                delivery.getDropoffLat(), delivery.getDropoffLng());

        // Every fix's score is retained, not only the flagged ones, so the admin
        // panel can show the trajectory instead of a bare yes/no. The trail
        // never throws: a lost trail is cheaper than a lost alert.
        fraudTrailStore.record(delivery.getId(), verdict);

        if (!verdict.shouldNotify()) {
            return verdict;
        }

        String message = String.format(Locale.ROOT,
                "Suspicious trajectory detected: score %.0f%% (threshold %.0f%%), "
                        + "%.0f m/s, %s, %.0f km from the drop-off.",
                verdict.score() * 100, verdict.threshold() * 100,
                verdict.speedMps(),
                verdict.stallSeconds() >= 90
                        ? String.format(Locale.ROOT, "no progress for %d min",
                                Math.round(verdict.stallSeconds() / 60))
                        : "moving",
                verdict.distanceToTargetM() / 1000.0);

        log.warn("fraud alert on delivery {} (courier {}): {}", delivery.getId(), courier.getId(), message);

        // Alerts are admin-only: an automatic run-rule flag is triage evidence,
        // not a finding. Telling the client "under review" at ~8% base-rate
        // precision would alarm customers and unfairly stigmatise couriers
        // before any human review (review finding #1).
        if (userRepository != null) {
            String adminMessage = "Trajectory anomaly flagged for admin review on delivery '"
                    + delivery.getDescription() + "' (score "
                    + Math.round(verdict.score() * 100) + "%, threshold "
                    + Math.round(verdict.threshold() * 100)
                    + "%). Open the integrity panel; no automatic conclusion.";
            List<User> admins = userRepository.findByRole(Role.ADMIN);
            if (admins != null) {
                for (User admin : admins) {
                    notificationService.createNotification(admin, adminMessage);
                }
            }
        }
        return verdict;
    }

    /**
     * Another delivery on the courier's round is actually on tour
     * (IN_TRANSIT or ARRIVED). Merely ASSIGNED stops are planned, not being
     * served/broadcast concurrently, and must not disable scoring of a single
     * active delivery. (A truly multi-stop-aware model for planned stops is
     * post-exam work.)
     */
    private boolean hasConcurrentActiveDelivery(Delivery delivery) {
        User courier = delivery.getCourier();
        if (courier == null || courier.getId() == null || delivery.getId() == null) {
            return false;
        }
        List<Delivery> round = deliveryRepository.findByCourierOrderByCreatedAtDesc(courier);
        if (round == null) {
            return false;
        }
        return round.stream()
                .filter(other -> other != null && other.getId() != null
                        && !delivery.getId().equals(other.getId()))
                .anyMatch(other -> other.getStatus() == DeliveryStatus.IN_TRANSIT
                        || other.getStatus() == DeliveryStatus.ARRIVED);
    }

    public LocationUpdateRequest getCourierLocation(UUID deliveryId) {
        String json;
        try {
            json = redisTemplate.opsForValue().get("livreur:position:" + deliveryId);
        } catch (Exception e) {
            // Redis holds the live marker, never the order itself. A read failure
            // must not take down a list that is otherwise perfectly readable:
            // otherwise a single IN_TRANSIT delivery turns every listing that
            // contains it into a 500. This is the same contract as the write
            // path above -- losing a coordinate is cheaper than losing the order
            // -- and it is what keeps the platform usable when the cache is
            // unreachable (e.g. a cache provisioned in another region than the
            // backend).
            log.warn("could not read courier position for delivery {}: {}", deliveryId, e.toString());
            return null;
        }
        if (json != null) {
            try {
                return objectMapper.readValue(json, LocationUpdateRequest.class);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        return null;
    }

    /**
     * Client access to a courier's position, restricted to the client who owns the
     * order. Without this check any authenticated client could follow any delivery
     * by guessing its UUID (IDOR).
     *
     * <p>A delivery that is not yours reports the same thing as a delivery that
     * does not exist, on purpose. Distinguishing the two would turn this endpoint
     * into an existence oracle: an attacker enumerating UUIDs could tell "this
     * order is real, just not mine" from "this order is not real", which is how a
     * guessable-identifier leak is turned into a map of the order book.
     */
    public LocationUpdateRequest getCourierLocationForClient(UUID deliveryId, User client) {
        Delivery delivery = deliveryRepository.findById(deliveryId).orElse(null);
        if (delivery == null || !delivery.getClient().getId().equals(client.getId())) {
            throw new IllegalArgumentException("Delivery not found");
        }
        return getCourierLocation(deliveryId);
    }
}
