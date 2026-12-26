package com.delivery.backend.modules.delivery;

import com.delivery.backend.modules.ai.FraudTrailStore;
import com.delivery.backend.modules.ai.RouteBreadcrumbStore;
import com.delivery.backend.modules.ai.TrajectoryFraudService;
import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.delivery.dto.LocationUpdateRequest;
import com.delivery.backend.modules.notification.NotificationService;
import com.delivery.backend.modules.telemetry.GpsTimeSeriesStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Live GPS tracking path, extracted from {@code DeliveryService} so the order
 * lifecycle and the high-frequency position path can evolve (and be tested)
 * independently.
 *
 * <p>Pipeline for one fix: validate courier assignment + IN_TRANSIT status,
 * write the short-lived latest position in Redis, append the coordinate
 * breadcrumb for route deviation, fan out on the WebSocket topic, score with
 * the in-process trajectory model (persisting the score trail and alerting),
 * then record the fix in InfluxDB when enabled. Each side channel is
 * best-effort; losing a coordinate/alert must not lose the broadcast.
 */
@Service
public class CourierTrackingService {

    private static final Logger log = LoggerFactory.getLogger(CourierTrackingService.class);

    private final DeliveryRepository deliveryRepository;
    private final NotificationService notificationService;
    private final RedisTemplate<String, String> redisTemplate;
    private final SimpMessagingTemplate messagingTemplate;
    private final ObjectMapper objectMapper;
    private final TrajectoryFraudService trajectoryFraudService;
    private final FraudTrailStore fraudTrailStore;
    private final RouteBreadcrumbStore routeBreadcrumbStore;
    private final GpsTimeSeriesStore gpsTimeSeriesStore;

    public CourierTrackingService(
            DeliveryRepository deliveryRepository,
            NotificationService notificationService,
            RedisTemplate<String, String> redisTemplate,
            SimpMessagingTemplate messagingTemplate,
            ObjectMapper objectMapper,
            TrajectoryFraudService trajectoryFraudService,
            FraudTrailStore fraudTrailStore,
            RouteBreadcrumbStore routeBreadcrumbStore,
            GpsTimeSeriesStore gpsTimeSeriesStore) {
        this.deliveryRepository = deliveryRepository;
        this.notificationService = notificationService;
        this.redisTemplate = redisTemplate;
        this.messagingTemplate = messagingTemplate;
        this.objectMapper = objectMapper;
        this.trajectoryFraudService = trajectoryFraudService;
        this.fraudTrailStore = fraudTrailStore;
        this.routeBreadcrumbStore = routeBreadcrumbStore;
        this.gpsTimeSeriesStore = gpsTimeSeriesStore;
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

        if (delivery.getStatus() != DeliveryStatus.IN_TRANSIT) {
            throw new IllegalArgumentException("Delivery must be IN_TRANSIT to update location");
        }

        try {
            String json = objectMapper.writeValueAsString(new LocationUpdateRequest(latitude, longitude));
            redisTemplate.opsForValue().set("livreur:position:" + deliveryId, json, 30, TimeUnit.SECONDS);
        } catch (Exception e) {
            e.printStackTrace();
        }

        // Keep the coordinate breadcrumb (lat/lng/at) for the route-deviation
        // signal. Best-effort like the score trail, and null-guarded so tests
        // that construct the service without Redis do not change behaviour.
        if (routeBreadcrumbStore != null && latitude != null && longitude != null) {
            routeBreadcrumbStore.record(deliveryId, latitude, longitude, System.currentTimeMillis(), source);
        }

        messagingTemplate.convertAndSend("/topic/colis/" + deliveryId,
            new LocationUpdateRequest(latitude, longitude));

        // AI fraud detection. Runs after the position is published so a detection
        // problem can never block a courier's broadcast -- losing a coordinate is
        // a worse failure than losing an alert, and the two must not share a fate.
        // The verdict is returned so the controller can persist the exact
        // features that were scored for the opt-in field dataset (#5a).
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

        // The client sees an unverified-delivery notice rather than the internal
        // suspicion: what they need to know is that the proof of delivery is
        // contested, not that a model fired.
        if (delivery.getClient() != null) {
            notificationService.createNotification(delivery.getClient(),
                    "Your delivery '" + delivery.getDescription()
                            + "' is being verified. Delivery proof is under review.");
        }
        return verdict;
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
            // unreachable (e.g. a Render Key Value provisioned in another region
            // than the backend).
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
