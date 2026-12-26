package com.delivery.backend.modules.ai;

import com.delivery.backend.modules.auth.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Admin feedback loop for flagged trajectories.
 *
 * <p>Lives under {@code /api/v1/admin/**}, so the existing security rule already
 * restricts it to ADMIN. The reviewer is taken from the authenticated principal,
 * never from the request body.
 */
@RestController
@RequestMapping("/api/v1/admin/deliveries")
public class TrajectoryReviewController {

    private final TrajectoryReviewService reviews;
    private final FraudTrailStore trails;

    public TrajectoryReviewController(TrajectoryReviewService reviews, FraudTrailStore trails) {
        this.reviews = reviews;
        this.trails = trails;
    }

    /** Every saved review, newest first, for the dashboard and label exports. */
    @GetMapping("/trajectory-reviews")
    public ResponseEntity<List<TrajectoryReviewService.View>> list() {
        return ResponseEntity.ok(reviews.list().stream()
                .map(TrajectoryReviewService.View::of)
                .toList());
    }

    @PreAuthorize("@abac.can(authentication.principal, #id, 'READ_TRAJECTORY')")
    @GetMapping("/{id}/trajectory-review")
    public ResponseEntity<TrajectoryReviewService.View> get(@PathVariable UUID id) {
        return reviews.find(id)
                .map(TrajectoryReviewService.View::of)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Upserts the admin's decision for a delivery.
     *
     * <p>409 when the delivery has no scored trail: a review labels evidence that
     * existed, and accepting a decision for a delivery nobody scored would create
     * a label with no run behind it.
     */
    @PreAuthorize("@abac.can(authentication.principal, #id, 'WRITE_REVIEW')")
    @PutMapping("/{id}/trajectory-review")
    public ResponseEntity<TrajectoryReviewService.View> save(
            @PathVariable UUID id,
            @Valid @RequestBody ReviewRequest request,
            @AuthenticationPrincipal User admin) {
        FraudTrailStore.Trail trail = trails.trail(id);
        if (trail == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
        TrajectoryReview saved = reviews.record(
                id, request.decision(), request.note(), admin.getId(), trail);
        return ResponseEntity.ok(TrajectoryReviewService.View.of(saved));
    }

    public record ReviewRequest(
            @NotNull ReviewDecision decision,
            @Size(max = TrajectoryReviewService.MAX_NOTE_LENGTH) String note) {
    }
}
