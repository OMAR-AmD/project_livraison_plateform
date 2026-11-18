package com.delivery.backend.modules.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FraudPredictionServiceTest {

    private final FraudPredictionService service =
            new FraudPredictionService(TrajectoryFraudModel.load());

    @Test
    @DisplayName("normal driving stays below the shipped threshold")
    void normalDrivingIsNotFlagged() {
        FraudPredictionResponse response = service.predict(new FraudPredictionRequest(
                14.625024987489027, -0.01960246729004691, 2760.534991864168,
                0.45630578228878105, 28.047888420037395, 60.587412285492405,
                70.0, 7.468776808697749));

        assertTrue(response.score() < response.threshold(), "normal vector was flagged");
        assertFalse(response.fraud());
        assertEquals(60, response.trees());
    }

    @Test
    @DisplayName("a teleport/sprint vector is flagged by the same model")
    void sprintIsFlagged() {
        FraudPredictionResponse response = service.predict(new FraudPredictionRequest(
                58.56112611006381, 1.8913239107107713, 4136.541319494003,
                0.29006207512640103, 112.41960822547014, 42.85329801172918,
                0.0, 44.66340652233284));

        assertTrue(response.score() >= response.threshold(), "sprint vector was not flagged");
        assertTrue(response.fraud());
    }

    @Test
    @DisplayName("a parked courier far from the target is flagged")
    void parkedCourierIsFlagged() {
        FraudPredictionResponse response = service.predict(new FraudPredictionRequest(
                0.7192267167494404, 0.06792333850560438, 3624.1939308113406,
                0.046394248166461316, 68.2827701106932, 2.8103065649787595,
                430.0, 0.7183634609975798));

        assertTrue(response.score() >= response.threshold(), "parked vector was not flagged");
        assertTrue(response.fraud());
    }

    @Test
    @DisplayName("the response reports the shipped artifact, not a fresh fit")
    void reportsShippedArtifact() {
        FraudPredictionResponse response = service.predict(new FraudPredictionRequest(
                0.0, 0.0, 1000.0, 0.0, 0.0, 0.0, 0.0, 0.0));

        assertEquals(0.82, response.threshold(), 1e-9);
        assertEquals(60, response.trees());
        assertTrue(response.synthetic(), "this prototype must disclose synthetic training data");
    }
}
