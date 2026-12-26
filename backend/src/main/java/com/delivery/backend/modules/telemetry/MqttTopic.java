package com.delivery.backend.modules.telemetry;

import java.util.Optional;
import java.util.UUID;

/**
 * Semantic MQTT topic grammar for courier telemetry:
 *
 * <pre>
 * swiftdeliver/v1/couriers/{courierId}/deliveries/{deliveryId}/position
 * </pre>
 *
 * Levels: product / version / entity / entity-id / sub-entity / sub-entity-id /
 * event. Identifiers are UUIDs, so parsing is exact and rejects anything else.
 * Documented in docs/architecture/MQTT_TOPICS.md.
 */
public final class MqttTopic {

    public static final String FILTER = "swiftdeliver/v1/couriers/+/deliveries/+/position";

    private MqttTopic() {
    }

    public record Parsed(UUID courierId, UUID deliveryId) {
    }

    public static String topicFor(UUID courierId, UUID deliveryId) {
        return "swiftdeliver/v1/couriers/" + courierId
                + "/deliveries/" + deliveryId + "/position";
    }

    public static Optional<Parsed> parse(String topic) {
        if (topic == null) {
            return Optional.empty();
        }
        String[] parts = topic.split("/");
        if (parts.length != 7
                || !"swiftdeliver".equals(parts[0])
                || !"v1".equals(parts[1])
                || !"couriers".equals(parts[2])
                || !"deliveries".equals(parts[4])
                || !"position".equals(parts[6])) {
            return Optional.empty();
        }
        try {
            return Optional.of(new Parsed(
                    UUID.fromString(parts[3]),
                    UUID.fromString(parts[5])));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
