package com.delivery.backend.modules.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FraudPredictionServiceTest {

    private final TrajectoryFraudModel model = TrajectoryFraudModel.load();
    private final FraudPredictionService service = new FraudPredictionService(model);

    @Test
    @DisplayName("normal driving stays below the shipped threshold")
    void normalDrivingIsNotFlagged() {
        FraudPredictionResponse response = service.predict(new FraudPredictionRequest(
                8.88552937, 0.39470986, 2925.04927067,
                0.11247865, 8.71874401, 6.52351893,
                0.0, 8.82969145));

        assertTrue(response.score() < response.threshold(), "normal vector was flagged");
        assertFalse(response.fraud());
        assertEquals(model.treeCount(), response.trees());
    }

    @Test
    @DisplayName("a teleport/sprint vector is flagged by the same model")
    void sprintIsFlagged() {
        FraudPredictionResponse response = service.predict(new FraudPredictionRequest(
                47.49547291, 3.81882213, 627.09824234,
                0.81541167, 100.78017284, 165.29768375,
                10.0, -42.0592874));

        assertTrue(response.score() >= response.threshold(), "sprint vector was not flagged");
        assertTrue(response.fraud());
    }

    @Test
    @DisplayName("a parked courier far from the target is flagged")
    void parkedCourierIsFlagged() {
        FraudPredictionResponse response = service.predict(new FraudPredictionRequest(
                0.67414287, -0.08854392, 1365.21849115,
                0.5528221, 171.9391663, 134.68903588,
                110.0, -0.47325286));

        assertTrue(response.score() >= response.threshold(), "parked vector was not flagged");
        assertTrue(response.fraud());
    }

    @Test
    @DisplayName("the response reports the shipped artifact, not a fresh fit")
    void reportsShippedArtifact() {
        FraudPredictionResponse response = service.predict(new FraudPredictionRequest(
                0.0, 0.0, 1000.0, 0.0, 0.0, 0.0, 0.0, 0.0));

        assertEquals(model.threshold(), response.threshold(), 1e-12);
        assertEquals(model.treeCount(), response.trees());
        assertTrue(response.synthetic(), "this prototype must disclose synthetic training data");
    }
}
