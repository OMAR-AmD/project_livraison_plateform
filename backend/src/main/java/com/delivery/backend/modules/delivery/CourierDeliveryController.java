package com.delivery.backend.modules.delivery;

import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.delivery.dto.DeliveryResponse;
import com.delivery.backend.modules.delivery.dto.DeliveryStatusUpdateRequest;
import com.delivery.backend.modules.field.FieldTraceRecorder;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/courier/deliveries")
public class CourierDeliveryController {

    private final DeliveryService deliveryService;
    private final RouteOptimizationService routeOptimizationService;
    private final FieldTraceRecorder fieldTraceRecorder;

    public CourierDeliveryController(DeliveryService deliveryService,
                                     RouteOptimizationService routeOptimizationService,
                                     FieldTraceRecorder fieldTraceRecorder) {
        this.deliveryService = deliveryService;
        this.routeOptimizationService = routeOptimizationService;
        this.fieldTraceRecorder = fieldTraceRecorder;
    }

    @GetMapping
    public ResponseEntity<List<DeliveryResponse>> getMyAssignedDeliveries(
            @AuthenticationPrincipal User courier) {
        return ResponseEntity.ok(deliveryService.getDeliveriesForCourier(courier));
    }

    /**
     * The caller's own track record: deliveries completed, still active, cancelled,
     * and their average rating.
     *
     * <p>Scoped to the authenticated courier — there is no id parameter, so one
     * courier cannot read another's numbers by changing the URL.
     */
    @GetMapping("/stats")
    public ResponseEntity<DeliveryService.CourierStatsDTO> getMyStats(
            @AuthenticationPrincipal User courier) {
        return ResponseEntity.ok(deliveryService.getCourierStats(courier));
    }

    @PreAuthorize("@abac.can(authentication.principal, #id, 'UPDATE_STATUS')")
    @PatchMapping("/{id}/status")
    public ResponseEntity<DeliveryResponse> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody DeliveryStatusUpdateRequest request,
            @AuthenticationPrincipal User courier) {
        return ResponseEntity.ok(deliveryService.updateDeliveryStatus(
                id, request.getStatus(), request.getLatitude(), request.getLongitude(),
                request.getHandoverCode(), courier));
    }

    @PreAuthorize("@abac.can(authentication.principal, #id, 'UPDATE_LOCATION')")
    @PatchMapping("/{id}/location")
    public ResponseEntity<Void> updateLocation(
            @PathVariable UUID id,
            @Valid @RequestBody com.delivery.backend.modules.delivery.dto.LocationUpdateRequest request,
            @AuthenticationPrincipal User courier) {
        var verdict = deliveryService.updateCourierLocation(
                id, request.getLatitude(), request.getLongitude(), courier,
                request.getSource() == null ? "API" : request.getSource().name());

        // Opt-in, best-effort field collection (#5a): this never throws and never
        // delays the response. Only real GPS fixes count toward the 150-run target.
        fieldTraceRecorder.record(
                id, courier.getId(), courier.isFieldDataConsent(), request.getSource(),
                request.getLatitude(), request.getLongitude(), verdict, Instant.now());

        return ResponseEntity.ok().build();
    }

    @GetMapping("/optimize")
    public ResponseEntity<RouteOptimizationResponse> optimizeMyRoute(
            @RequestParam double lat,
            @RequestParam double lng,
            @AuthenticationPrincipal User courier) {
        
        List<Delivery> myDeliveries = deliveryService.getRawDeliveriesForCourier(courier)
            .stream()
            .filter(d -> d.getStatus() == DeliveryStatus.ASSIGNED || d.getStatus() == DeliveryStatus.IN_TRANSIT || d.getStatus() == DeliveryStatus.ARRIVED)
            .toList();

        return ResponseEntity.ok(routeOptimizationService.optimizeDeliveries(lat, lng, myDeliveries));
    }
}
