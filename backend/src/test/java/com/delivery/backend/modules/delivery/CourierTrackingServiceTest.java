package com.delivery.backend.modules.delivery;

import com.delivery.backend.modules.ai.FraudTrailStore;
import com.delivery.backend.modules.ai.RouteBreadcrumbStore;
import com.delivery.backend.modules.ai.TrajectoryFraudService;
import com.delivery.backend.modules.auth.Role;
import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.auth.UserRepository;
import com.delivery.backend.modules.notification.NotificationService;
import com.delivery.backend.modules.telemetry.GpsTimeSeriesStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * P0 review fixes for the live tracking path:
 *  - automatic run-rule alerts go to admins only, never to the client;
 *  - ARRIVED still accepts location broadcasts (matching the courier UI);
 *  - a courier with concurrent active deliveries (multi-stop round) keeps
 *    live tracking but skips single-target scoring and breadcrumbs.
 */
class CourierTrackingServiceTest {

    private DeliveryRepository repository;
    private NotificationService notifications;
    private RedisTemplate<String, String> redis;
    private ValueOperations<String, String> ops;
    private TrajectoryFraudService trajectory;
    private FraudTrailStore trailStore;
    private RouteBreadcrumbStore breadcrumbs;
    private GpsTimeSeriesStore gps;
    private UserRepository users;
    private CourierTrackingService service;

    private User client;
    private User courier;
    private User admin;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(DeliveryRepository.class);
        notifications = mock(NotificationService.class);
        redis = mock(RedisTemplate.class);
        ops = mock(ValueOperations.class);
        trajectory = mock(TrajectoryFraudService.class);
        trailStore = mock(FraudTrailStore.class);
        breadcrumbs = mock(RouteBreadcrumbStore.class);
        gps = mock(GpsTimeSeriesStore.class);
        users = mock(UserRepository.class);

        when(redis.opsForValue()).thenReturn(ops);

        client = user("client@swift.com", Role.CLIENT);
        courier = user("courier@swift.com", Role.LIVREUR);
        admin = user("admin@swift.com", Role.ADMIN);

        service = new CourierTrackingService(repository, notifications, redis,
                new ObjectMapper(), trajectory, trailStore, breadcrumbs, gps, users);
    }

    private static User user(String email, Role role) {
        User u = new User(email, "x", role);
        u.setId(UUID.randomUUID());
        return u;
    }

    private Delivery delivery(DeliveryStatus status) {
        Delivery d = new Delivery("Review probe parcel", "pickup", "dropoff", client);
        d.setId(UUID.randomUUID());
        d.setCourier(courier);
        d.setStatus(status);
        d.setDropoffLat(33.5731);
        d.setDropoffLng(-7.5898);
        when(repository.findById(d.getId())).thenReturn(Optional.of(d));
        return d;
    }

    private static TrajectoryFraudService.Verdict flaggedVerdict() {
        return new TrajectoryFraudService.Verdict(
                0.91, 0.775, true, true, true,
                new double[8], 8.0, 0.0, 500.0);
    }

    @Test
    @DisplayName("an automatic run-rule flag notifies admins only, never the client")
    void automaticAlertIsAdminOnly() {
        Delivery d = delivery(DeliveryStatus.IN_TRANSIT);
        when(repository.findByCourierOrderByCreatedAtDesc(courier)).thenReturn(List.of(d));
        when(trajectory.evaluate(eq(d.getId()), anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(flaggedVerdict());
        when(users.findByRole(Role.ADMIN)).thenReturn(List.of(admin));

        service.updateCourierLocation(d.getId(), 33.58, -7.60, courier);

        verify(notifications).createNotification(eq(admin), contains("Trajectory anomaly flagged"));
        verify(notifications, never()).createNotification(eq(client), anyString());
    }

    @Test
    @DisplayName("ARRIVED deliveries still accept location broadcasts and are scored")
    void arrivedDeliveryAcceptsLocation() {
        Delivery d = delivery(DeliveryStatus.ARRIVED);
        when(repository.findByCourierOrderByCreatedAtDesc(courier)).thenReturn(List.of(d));
        when(trajectory.evaluate(eq(d.getId()), anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(flaggedVerdict());

        service.updateCourierLocation(d.getId(), 33.58, -7.60, courier);

        verify(trajectory).evaluate(eq(d.getId()), anyDouble(), anyDouble(), anyDouble(), anyDouble());
        verify(ops).set(eq("livreur:position:" + d.getId()), anyString(), anyLong(), any(TimeUnit.class));
        verify(breadcrumbs).record(eq(d.getId()), anyDouble(), anyDouble(), anyLong(), anyString());
    }

    @Test
    @DisplayName("a planned ASSIGNED stop alone does not disable single-target scoring")
    void assignedStopAloneDoesNotTriggerMultiStopGuard() {
        Delivery first = delivery(DeliveryStatus.IN_TRANSIT);
        Delivery planned = new Delivery("Planned stop", "pickup2", "dropoff2", client);
        planned.setId(UUID.randomUUID());
        planned.setCourier(courier);
        planned.setStatus(DeliveryStatus.ASSIGNED);
        when(repository.findByCourierOrderByCreatedAtDesc(courier)).thenReturn(List.of(first, planned));
        when(trajectory.evaluate(eq(first.getId()), anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(flaggedVerdict());

        service.updateCourierLocation(first.getId(), 33.58, -7.60, courier);

        verify(trajectory).evaluate(eq(first.getId()), anyDouble(), anyDouble(), anyDouble(), anyDouble());
    }

    @Test
    @DisplayName("a multi-stop round keeps live tracking but skips single-target scoring and breadcrumbs")
    void multiStopRoundSkipsSingleTargetSignals() {
        Delivery first = delivery(DeliveryStatus.IN_TRANSIT);
        Delivery second = new Delivery("Second stop", "pickup2", "dropoff2", client);
        second.setId(UUID.randomUUID());
        second.setCourier(courier);
        second.setStatus(DeliveryStatus.IN_TRANSIT);
        when(repository.findByCourierOrderByCreatedAtDesc(courier)).thenReturn(List.of(first, second));

        TrajectoryFraudService.Verdict verdict =
                service.updateCourierLocation(first.getId(), 33.58, -7.60, courier);

        assertNull(verdict, "no single-target verdict during a multi-stop round");
        verify(ops).set(eq("livreur:position:" + first.getId()), anyString(), anyLong(), any(TimeUnit.class));
        verifyNoInteractions(trajectory, trailStore);
        verify(breadcrumbs, never()).record(any(), anyDouble(), anyDouble(), anyLong(), anyString());
    }
}
