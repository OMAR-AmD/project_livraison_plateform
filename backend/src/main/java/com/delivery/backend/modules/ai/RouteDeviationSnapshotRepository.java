package com.delivery.backend.modules.ai;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface RouteDeviationSnapshotRepository extends JpaRepository<RouteDeviationSnapshot, UUID> {

    Optional<RouteDeviationSnapshot> findByDeliveryId(UUID deliveryId);

    java.util.List<RouteDeviationSnapshot> findByDeliveryIdIn(java.util.Collection<UUID> deliveryIds);
}
