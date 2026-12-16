package com.delivery.backend.modules.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TrajectoryReviewServiceTest {

    private TrajectoryReviewRepository repository;
    private TrajectoryReviewService service;

    @BeforeEach
    void setUp() {
        repository = mock(TrajectoryReviewRepository.class);
        service = new TrajectoryReviewService(repository);
    }

    private static FraudTrailStore.Trail trail(boolean flagged) {
        List<FraudTrailStore.Point> points = flagged
                ? List.of(
                        new FraudTrailStore.Point(1_000L, 0.80, true, 7.0, 0.0, 900.0, 0.775),
                        new FraudTrailStore.Point(2_000L, 0.82, true, 7.0, 0.0, 850.0, 0.775),
                        new FraudTrailStore.Point(3_000L, 0.99, true, 7.0, 0.0, 800.0, 0.775))
                : List.of(
                        new FraudTrailStore.Point(1_000L, 0.10, false, 7.0, 0.0, 900.0, 0.775));
        return new FraudTrailStore.Trail(
                UUID.randomUUID(), flagged ? 3 : 0, points.size(),
                flagged ? 0.99 : 0.10, flagged ? 0.99 : 0.10, 3_000L, 0.775, points);
    }

    @Test
    @DisplayName("a new review stores the decision, reviewer and trail snapshot")
    void createsReviewWithSnapshot() {
        UUID deliveryId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        FraudTrailStore.Trail trail = trail(true);

        when(repository.findByDeliveryId(deliveryId)).thenReturn(Optional.empty());
        when(repository.save(any(TrajectoryReview.class))).thenAnswer(inv -> inv.getArgument(0));

        TrajectoryReview saved = service.record(
                deliveryId, ReviewDecision.CONFIRMED, "  courier called  ", adminId, trail);

        assertEquals(deliveryId, saved.getDeliveryId());
        assertEquals(ReviewDecision.CONFIRMED, saved.getDecision());
        assertEquals("courier called", saved.getNote(), "note is trimmed");
        assertEquals(adminId, saved.getReviewedBy());
        assertNotNull(saved.getReviewedAt(), "review time is set by the service");
        assertTrue(saved.isFlagged(), "snapshot records the run-level flag");
        assertEquals(3, saved.getFlaggedFixes());
        assertEquals(3, saved.getTotalFixes());
        assertEquals(0.99, saved.getPeakScore(), 1e-9);
        assertEquals(0.775, saved.getThreshold(), 1e-9);
    }

    @Test
    @DisplayName("a blank note is stored as null, not as empty whitespace")
    void blankNoteBecomesNull() {
        UUID deliveryId = UUID.randomUUID();
        when(repository.findByDeliveryId(deliveryId)).thenReturn(Optional.empty());
        when(repository.save(any(TrajectoryReview.class))).thenAnswer(inv -> inv.getArgument(0));

        TrajectoryReview saved = service.record(
                deliveryId, ReviewDecision.DISMISSED, "   ", UUID.randomUUID(), trail(false));

        assertNull(saved.getNote());
        assertEquals(ReviewDecision.DISMISSED, saved.getDecision());
        assertTrue(!saved.isFlagged(), "a dismissed single-fix trail keeps its unflagged snapshot");
    }

    @Test
    @DisplayName("reviewing the same delivery again updates the row instead of duplicating it")
    void updatesExistingReviewInPlace() {
        UUID deliveryId = UUID.randomUUID();
        TrajectoryReview existing = new TrajectoryReview();
        existing.setDeliveryId(deliveryId);
        existing.setDecision(ReviewDecision.ESCALATED);

        when(repository.findByDeliveryId(deliveryId)).thenReturn(Optional.of(existing));
        when(repository.save(any(TrajectoryReview.class))).thenAnswer(inv -> inv.getArgument(0));

        TrajectoryReview saved = service.record(
                deliveryId, ReviewDecision.CONFIRMED, "escalation done", UUID.randomUUID(), trail(true));

        assertSame(existing, saved, "the existing row is reused");
        assertEquals(ReviewDecision.CONFIRMED, existing.getDecision());
        assertEquals("escalation done", existing.getNote());
        verify(repository).save(existing);
    }

    @Test
    @DisplayName("a review without a trail is rejected rather than stored as evidence")
    void requiresTrail() {
        assertThrows(IllegalArgumentException.class, () -> service.record(
                UUID.randomUUID(), ReviewDecision.CONFIRMED, null, UUID.randomUUID(), null));
    }

    @Test
    @DisplayName("a note over 500 characters is rejected")
    void rejectsOverlongNote() {
        assertThrows(IllegalArgumentException.class, () -> service.record(
                UUID.randomUUID(), ReviewDecision.CONFIRMED, "x".repeat(501),
                UUID.randomUUID(), trail(true)));
    }
}
