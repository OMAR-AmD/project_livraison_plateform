package com.delivery.backend.modules.ai;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TrajectoryReviewRepository extends JpaRepository<TrajectoryReview, UUID> {

    Optional<TrajectoryReview> findByDeliveryId(UUID deliveryId);

    List<TrajectoryReview> findAllByOrderByReviewedAtDesc();

    /** Counts prior reviews for a set of deliveries (used for courier history). */
    long countByDeliveryIdInAndDecision(java.util.Collection<UUID> deliveryIds,
                                        ReviewDecision decision);
}
