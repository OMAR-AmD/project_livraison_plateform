package com.delivery.backend.modules.ai;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DeliveryIntegrityControllerTest {

    private DeliveryIntegrityService integrity;
    private DeliveryIntegrityController controller;

    @BeforeEach
    void setUp() {
        integrity = mock(DeliveryIntegrityService.class);
        controller = new DeliveryIntegrityController(integrity);
    }

    @Test
    @DisplayName("returns the integrity signals for a known delivery")
    void returnsCase() {
        UUID id = UUID.randomUUID();
        DeliveryIntegrityService.IntegrityCase result = new DeliveryIntegrityService.IntegrityCase(
                id, List.of(), List.of(), 0, 0);
        when(integrity.caseFor(id)).thenReturn(Optional.of(result));

        ResponseEntity<DeliveryIntegrityService.IntegrityCase> response = controller.signals(id);

        assertEquals(200, response.getStatusCode().value());
        assertEquals(id, response.getBody().deliveryId());
    }

    @Test
    @DisplayName("returns 404 for an unknown delivery")
    void missingReturnsNotFound() {
        UUID id = UUID.randomUUID();
        when(integrity.caseFor(id)).thenReturn(Optional.empty());

        ResponseEntity<DeliveryIntegrityService.IntegrityCase> response = controller.signals(id);

        assertEquals(404, response.getStatusCode().value());
    }
}
