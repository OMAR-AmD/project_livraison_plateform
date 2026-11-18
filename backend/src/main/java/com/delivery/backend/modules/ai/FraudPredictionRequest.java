package com.delivery.backend.modules.ai;

import jakarta.validation.constraints.NotNull;

/**
 * One GPS fix, expressed as the eight movement features the forest was trained on.
 *
 * <p>This DTO is deliberately not the position-update DTO: the live GPS path
 * derives these features from successive coordinates, while this endpoint lets
 * an evaluator score a known vector directly and see the same model answer.
 */
public class FraudPredictionRequest {

    @NotNull(message = "speedMps is required")
    private Double speedMps;

    @NotNull(message = "accelMps2 is required")
    private Double accelMps2;

    @NotNull(message = "distanceToTargetM is required")
    private Double distanceToTargetM;

    @NotNull(message = "progressRatio is required")
    private Double progressRatio;

    @NotNull(message = "headingChangeDeg is required")
    private Double headingChangeDeg;

    @NotNull(message = "targetBearingErr is required")
    private Double targetBearingErr;

    @NotNull(message = "stallSeconds is required")
    private Double stallSeconds;

    @NotNull(message = "progressRate is required")
    private Double progressRate;

    public FraudPredictionRequest() {}

    public FraudPredictionRequest(Double speedMps, Double accelMps2, Double distanceToTargetM,
                                  Double progressRatio, Double headingChangeDeg,
                                  Double targetBearingErr, Double stallSeconds,
                                  Double progressRate) {
        this.speedMps = speedMps;
        this.accelMps2 = accelMps2;
        this.distanceToTargetM = distanceToTargetM;
        this.progressRatio = progressRatio;
        this.headingChangeDeg = headingChangeDeg;
        this.targetBearingErr = targetBearingErr;
        this.stallSeconds = stallSeconds;
        this.progressRate = progressRate;
    }

    public Double getSpeedMps() { return speedMps; }
    public void setSpeedMps(Double speedMps) { this.speedMps = speedMps; }

    public Double getAccelMps2() { return accelMps2; }
    public void setAccelMps2(Double accelMps2) { this.accelMps2 = accelMps2; }

    public Double getDistanceToTargetM() { return distanceToTargetM; }
    public void setDistanceToTargetM(Double distanceToTargetM) { this.distanceToTargetM = distanceToTargetM; }

    public Double getProgressRatio() { return progressRatio; }
    public void setProgressRatio(Double progressRatio) { this.progressRatio = progressRatio; }

    public Double getHeadingChangeDeg() { return headingChangeDeg; }
    public void setHeadingChangeDeg(Double headingChangeDeg) { this.headingChangeDeg = headingChangeDeg; }

    public Double getTargetBearingErr() { return targetBearingErr; }
    public void setTargetBearingErr(Double targetBearingErr) { this.targetBearingErr = targetBearingErr; }

    public Double getStallSeconds() { return stallSeconds; }
    public void setStallSeconds(Double stallSeconds) { this.stallSeconds = stallSeconds; }

    public Double getProgressRate() { return progressRate; }
    public void setProgressRate(Double progressRate) { this.progressRate = progressRate; }
}
