package com.delivery.backend.modules.ai;

import org.springframework.stereotype.Service;

/**
 * Thin service around the in-process forest: map the request to the exact
 * feature order the model was trained on, score once, and report the threshold
 * that produced the decision. No database, no network, no training.
 */
@Service
public class FraudPredictionService {

    private final TrajectoryFraudModel model;

    public FraudPredictionService(TrajectoryFraudModel model) {
        this.model = model;
    }

    public FraudPredictionResponse predict(FraudPredictionRequest request) {
        double[] features = {
                request.getSpeedMps(),
                request.getAccelMps2(),
                request.getDistanceToTargetM(),
                request.getProgressRatio(),
                request.getHeadingChangeDeg(),
                request.getTargetBearingErr(),
                request.getStallSeconds(),
                request.getProgressRate()
        };
        double score = model.score(features);
        double threshold = model.threshold();
        return new FraudPredictionResponse(score, threshold, score >= threshold,
                model.treeCount(), model.trainedOnSyntheticData());
    }
}
