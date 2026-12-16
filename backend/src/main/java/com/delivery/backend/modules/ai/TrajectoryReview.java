package com.delivery.backend.modules.ai;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One admin review per delivery: the human label for a flagged trajectory.
 *
 * <p>Unlike the Redis score trail (which expires after six hours), this row is
 * meant to outlive the trail. It keeps the decision, who made it and a snapshot
 * of what was on screen (flagged flag, fix counts, peak score, threshold), so a
 * later analysis can tell a confirmed anomaly from a dismissed false alarm even
 * after the raw score curve is gone.
 */
@Entity
@Table(name = "trajectory_reviews",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_trajectory_reviews_delivery", columnNames = "delivery_id"))
public class TrajectoryReview {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "delivery_id", nullable = false, unique = true)
    private UUID deliveryId;

    @Enumerated(EnumType.STRING)
    @Column(name = "decision", nullable = false, length = 16)
    private ReviewDecision decision;

    @Column(name = "note", length = 500)
    private String note;

    @Column(name = "reviewed_by", nullable = false)
    private UUID reviewedBy;

    @Column(name = "reviewed_at", nullable = false)
    private LocalDateTime reviewedAt;

    @Column(name = "flagged", nullable = false)
    private boolean flagged;

    @Column(name = "flagged_fixes", nullable = false)
    private int flaggedFixes;

    @Column(name = "total_fixes", nullable = false)
    private int totalFixes;

    @Column(name = "peak_score", nullable = false)
    private double peakScore;

    @Column(name = "threshold", nullable = false)
    private double threshold;

    public TrajectoryReview() {
    }

    public UUID getId() { return id; }
    public UUID getDeliveryId() { return deliveryId; }
    public void setDeliveryId(UUID deliveryId) { this.deliveryId = deliveryId; }
    public ReviewDecision getDecision() { return decision; }
    public void setDecision(ReviewDecision decision) { this.decision = decision; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public UUID getReviewedBy() { return reviewedBy; }
    public void setReviewedBy(UUID reviewedBy) { this.reviewedBy = reviewedBy; }
    public LocalDateTime getReviewedAt() { return reviewedAt; }
    public void setReviewedAt(LocalDateTime reviewedAt) { this.reviewedAt = reviewedAt; }
    public boolean isFlagged() { return flagged; }
    public void setFlagged(boolean flagged) { this.flagged = flagged; }
    public int getFlaggedFixes() { return flaggedFixes; }
    public void setFlaggedFixes(int flaggedFixes) { this.flaggedFixes = flaggedFixes; }
    public int getTotalFixes() { return totalFixes; }
    public void setTotalFixes(int totalFixes) { this.totalFixes = totalFixes; }
    public double getPeakScore() { return peakScore; }
    public void setPeakScore(double peakScore) { this.peakScore = peakScore; }
    public double getThreshold() { return threshold; }
    public void setThreshold(double threshold) { this.threshold = threshold; }
}
