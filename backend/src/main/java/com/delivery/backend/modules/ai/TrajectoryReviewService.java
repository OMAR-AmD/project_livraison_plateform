package com.delivery.backend.modules.ai;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Records the admin's decision on a flagged trajectory as a persistent label.
 *
 * <p>The review is upserted by delivery: an admin can change their mind, and the
 * row keeps the latest decision plus a snapshot of the trail that was on screen
 * when it was made. This is the feedback half of the loop — the model keeps
 * scoring, the rule keeps flagging, and these rows say which flags were real.
 */
@Service
public class TrajectoryReviewService {

    public static final int MAX_NOTE_LENGTH = 500;

    private final TrajectoryReviewRepository reviews;

    public TrajectoryReviewService(TrajectoryReviewRepository reviews) {
        this.reviews = reviews;
    }

    @Transactional
    public TrajectoryReview record(UUID deliveryId, ReviewDecision decision, String note,
                                   UUID reviewerId, FraudTrailStore.Trail trail) {
        if (deliveryId == null || decision == null || reviewerId == null || trail == null) {
            throw new IllegalArgumentException("deliveryId, decision, reviewerId and trail are required");
        }
        String cleanNote = normalizeNote(note);

        TrajectoryReview review = reviews.findByDeliveryId(deliveryId)
                .orElseGet(TrajectoryReview::new);
        review.setDeliveryId(deliveryId);
        review.setDecision(decision);
        review.setNote(cleanNote);
        review.setReviewedBy(reviewerId);
        review.setReviewedAt(LocalDateTime.now());
        review.setFlagged(trail.flagged());
        review.setFlaggedFixes(trail.flaggedFixes());
        review.setTotalFixes(trail.totalFixes());
        review.setPeakScore(trail.peakScore());
        review.setThreshold(trail.threshold());
        return reviews.save(review);
    }

    @Transactional(readOnly = true)
    public List<TrajectoryReview> list() {
        return reviews.findAllByOrderByReviewedAtDesc();
    }

    @Transactional(readOnly = true)
    public Optional<TrajectoryReview> find(UUID deliveryId) {
        return reviews.findByDeliveryId(deliveryId);
    }

    private static String normalizeNote(String note) {
        if (note == null) {
            return null;
        }
        String stripped = note.strip();
        if (stripped.isEmpty()) {
            return null;
        }
        if (stripped.length() > MAX_NOTE_LENGTH) {
            throw new IllegalArgumentException(
                    "note must be at most " + MAX_NOTE_LENGTH + " characters");
        }
        return stripped;
    }

    /** API view of a review; keeps the entity out of the JSON contract. */
    public record View(UUID id, UUID deliveryId, ReviewDecision decision, String note,
                       UUID reviewedBy, LocalDateTime reviewedAt, boolean flagged,
                       int flaggedFixes, int totalFixes, double peakScore, double threshold) {

        public static View of(TrajectoryReview review) {
            return new View(
                    review.getId(),
                    review.getDeliveryId(),
                    review.getDecision(),
                    review.getNote(),
                    review.getReviewedBy(),
                    review.getReviewedAt(),
                    review.isFlagged(),
                    review.getFlaggedFixes(),
                    review.getTotalFixes(),
                    review.getPeakScore(),
                    review.getThreshold());
        }
    }
}
