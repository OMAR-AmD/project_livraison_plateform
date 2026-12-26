package com.delivery.backend.modules.ai;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Durable summary of a delivery's route-deviation check, computed at completion.
 *
 * <p>The GPS breadcrumbs live in Redis with a six-hour TTL. This row keeps the
 * measured numbers (path length, OSRM distance, furthest off-route distance,
 * detour ratio, state and detail) so the admin panel can still show the
 * signal after the breadcrumb trail has expired. One row per delivery.
 */
@Entity
@Table(name = "route_deviation_snapshots",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_route_deviation_snapshots_delivery", columnNames = "delivery_id"))
public class RouteDeviationSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "delivery_id", nullable = false, unique = true)
    private UUID deliveryId;

    @Column(name = "state", nullable = false, length = 16)
    private String state;

    @Column(name = "detail", nullable = false, length = 500)
    private String detail;

    @Column(name = "path_m", nullable = false)
    private double pathM;

    @Column(name = "route_m", nullable = false)
    private double routeM;

    @Column(name = "max_deviation_m", nullable = false)
    private double maxDeviationM;

    @Column(name = "detour_ratio", nullable = false)
    private double detourRatio;

    @Column(name = "fix_count", nullable = false)
    private int fixCount;

    @Column(name = "computed_at", nullable = false)
    private LocalDateTime computedAt;

    /**
     * Provenance of the breadcrumbs used for this snapshot: FIELD (real phone
     * GPS), SIMULATED (dashboard simulator) or UNVERIFIED (other transport).
     * Null for rows created before provenance was tracked.
     */
    @Column(name = "data_source", length = 16)
    private String dataSource;

    public RouteDeviationSnapshot() {
    }

    public UUID getId() { return id; }
    public UUID getDeliveryId() { return deliveryId; }
    public void setDeliveryId(UUID deliveryId) { this.deliveryId = deliveryId; }
    public String getState() { return state; }
    public void setState(String state) { this.state = state; }
    public String getDetail() { return detail; }
    public void setDetail(String detail) { this.detail = detail; }
    public double getPathM() { return pathM; }
    public void setPathM(double pathM) { this.pathM = pathM; }
    public double getRouteM() { return routeM; }
    public void setRouteM(double routeM) { this.routeM = routeM; }
    public double getMaxDeviationM() { return maxDeviationM; }
    public void setMaxDeviationM(double maxDeviationM) { this.maxDeviationM = maxDeviationM; }
    public double getDetourRatio() { return detourRatio; }
    public void setDetourRatio(double detourRatio) { this.detourRatio = detourRatio; }
    public int getFixCount() { return fixCount; }
    public void setFixCount(int fixCount) { this.fixCount = fixCount; }
    public LocalDateTime getComputedAt() { return computedAt; }
    public void setComputedAt(LocalDateTime computedAt) { this.computedAt = computedAt; }
    public String getDataSource() { return dataSource; }
    public void setDataSource(String dataSource) { this.dataSource = dataSource; }
}
