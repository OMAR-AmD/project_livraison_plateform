package com.delivery.backend.modules.ai;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Admin-only scoring endpoint for a known feature vector.
 *
 * <p>It is intentionally separate from the live GPS path: the evaluator can
 * send a documented vector and see the shipped model's answer without faking a
 * trajectory. Authorization is the existing /api/v1/admin/** ADMIN rule.
 */
@RestController
@RequestMapping("/api/v1/admin/fraud")
public class FraudPredictionController {

    private final FraudPredictionService predictionService;

    public FraudPredictionController(FraudPredictionService predictionService) {
        this.predictionService = predictionService;
    }

    @PostMapping("/predict")
    public ResponseEntity<FraudPredictionResponse> predict(
            @Valid @RequestBody FraudPredictionRequest request) {
        return ResponseEntity.ok(predictionService.predict(request));
    }
}
