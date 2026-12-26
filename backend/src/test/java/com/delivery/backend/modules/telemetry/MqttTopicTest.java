package com.delivery.backend.modules.telemetry;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MqttTopicTest {

    @Test
    @DisplayName("the semantic position topic parses courier and delivery UUIDs")
    void parsesSemanticTopic() {
        UUID courier = UUID.randomUUID();
        UUID delivery = UUID.randomUUID();
        String topic = MqttTopic.topicFor(courier, delivery);

        Optional<MqttTopic.Parsed> parsed = MqttTopic.parse(topic);

        assertTrue(parsed.isPresent());
        assertEquals(courier, parsed.get().courierId());
        assertEquals(delivery, parsed.get().deliveryId());
    }

    @Test
    @DisplayName("wrong prefix, version, event, missing level or non-UUID ids are rejected")
    void rejectsMalformedTopics() {
        String courier = UUID.randomUUID().toString();
        String delivery = UUID.randomUUID().toString();
        assertTrue(MqttTopic.parse(null).isEmpty());
        assertTrue(MqttTopic.parse("swiftdeliver/v1/couriers/" + courier + "/deliveries/" + delivery).isEmpty());
        assertTrue(MqttTopic.parse("swiftdeliver/v2/couriers/" + courier + "/deliveries/" + delivery + "/position").isEmpty());
        assertTrue(MqttTopic.parse("other/v1/couriers/" + courier + "/deliveries/" + delivery + "/position").isEmpty());
        assertTrue(MqttTopic.parse("swiftdeliver/v1/couriers/" + courier + "/deliveries/" + delivery + "/status").isEmpty());
        assertTrue(MqttTopic.parse("swiftdeliver/v1/couriers/not-a-uuid/deliveries/" + delivery + "/position").isEmpty());
        assertTrue(MqttTopic.parse("swiftdeliver/v1/couriers/" + courier + "/deliveries/not-a-uuid/position").isEmpty());
    }
}
