package com.delivery.backend.modules.ai;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * Admin-only read of the independent evidence signals for one delivery.
 *
 * <p>Lives under {@code /api/v1/admin/**}, so the existing security rule already
 * restricts it to ADMIN.
 */
@RestController
@RequestMapping("/api/v1/admin/deliveries")
public class DeliveryIntegrityController {

    private final DeliveryIntegrityService integrity;

    public DeliveryIntegrityController(DeliveryIntegrityService integrity) {
        this.integrity = integrity;
    }

    @PreAuthorize("@abac.can(authentication.principal, #id, 'READ_TRAJECTORY')")
    @GetMapping("/{id}/integrity-signals")
    public ResponseEntity<DeliveryIntegrityService.IntegrityCase> signals(@PathVariable UUID id) {
        return integrity.caseFor(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }
}
