package com.delivery.backend.modules.ai;

/**
 * A single-fix score from the shipped forest.
 *
 * <p>{@code fraud} here means "this fix crossed the threshold", not "the courier
 * is guilty". The run-level alert still requires k=3 consecutive flagged fixes
 * or one fix at or above 0.97, and an admin reviews the trail.
 */
public record FraudPredictionResponse(double score, double threshold, boolean fraud,
                                      int trees, boolean synthetic) {
}
