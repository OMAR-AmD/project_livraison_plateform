package com.delivery.backend.modules.ai;

import com.delivery.backend.modules.auth.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TrajectoryReviewControllerTest {

    private TrajectoryReviewService reviews;
    private FraudTrailStore trails;
    private TrajectoryReviewController controller;

    @BeforeEach
    void setUp() {
        reviews = mock(TrajectoryReviewService.class);
        trails = mock(FraudTrailStore.class);
        controller = new TrajectoryReviewController(reviews, trails);
    }

    private static User admin(UUID id) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        return user;
    }

    private static FraudTrailStore.Trail trail(UUID deliveryId) {
        List<FraudTrailStore.Point> points = List.of(
                new FraudTrailStore.Point(1_000L, 0.99, true, 7.0, 0.0, 900.0, 0.775));
        return new FraudTrailStore.Trail(
                deliveryId, 1, 1, 0.99, 0.99, 1_000L, 0.775, points);
    }

    @Test
    @DisplayName("saving a review uses the authenticated admin, not a body field")
    void saveUsesPrincipalAsReviewer() {
        UUID deliveryId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        FraudTrailStore.Trail trail = trail(deliveryId);
        when(trails.trail(deliveryId)).thenReturn(trail);

        TrajectoryReview stored = new TrajectoryReview();
        stored.setDeliveryId(deliveryId);
        stored.setDecision(ReviewDecision.DISMISSED);
        when(reviews.record(deliveryId, ReviewDecision.DISMISSED, "called courier", adminId, trail))
                .thenReturn(stored);

        ResponseEntity<TrajectoryReviewService.View> response = controller.save(
                deliveryId,
                new TrajectoryReviewController.ReviewRequest(ReviewDecision.DISMISSED, "called courier"),
                admin(adminId));

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertEquals(deliveryId, response.getBody().deliveryId());
        assertEquals(ReviewDecision.DISMISSED, response.getBody().decision());
        verify(reviews).record(deliveryId, ReviewDecision.DISMISSED, "called courier", adminId, trail);
    }

    @Test
    @DisplayName("a delivery with no scored trail returns 409 and stores nothing")
    void saveWithoutTrailIsConflict() {
        UUID deliveryId = UUID.randomUUID();
        when(trails.trail(deliveryId)).thenReturn(null);

        ResponseEntity<TrajectoryReviewService.View> response = controller.save(
                deliveryId,
                new TrajectoryReviewController.ReviewRequest(ReviewDecision.CONFIRMED, null),
                admin(UUID.randomUUID()));

        assertEquals(409, response.getStatusCode().value());
        verify(reviews, never()).record(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("reading a missing review returns 404, not an empty decision")
    void getMissingReturnsNotFound() {
        UUID deliveryId = UUID.randomUUID();
        when(reviews.find(deliveryId)).thenReturn(Optional.empty());

        ResponseEntity<TrajectoryReviewService.View> response = controller.get(deliveryId);

        assertEquals(404, response.getStatusCode().value());
    }

    @Test
    @DisplayName("listing reviews returns views newest-first as the service provides them")
    void listReturnsViews() {
        TrajectoryReview first = new TrajectoryReview();
        first.setDeliveryId(UUID.randomUUID());
        first.setDecision(ReviewDecision.CONFIRMED);
        TrajectoryReview second = new TrajectoryReview();
        second.setDeliveryId(UUID.randomUUID());
        second.setDecision(ReviewDecision.ESCALATED);
        when(reviews.list()).thenReturn(List.of(first, second));

        ResponseEntity<List<TrajectoryReviewService.View>> response = controller.list();

        assertEquals(200, response.getStatusCode().value());
        assertEquals(2, response.getBody().size());
        assertEquals(ReviewDecision.CONFIRMED, response.getBody().get(0).decision());
        assertEquals(ReviewDecision.ESCALATED, response.getBody().get(1).decision());
    }
}
