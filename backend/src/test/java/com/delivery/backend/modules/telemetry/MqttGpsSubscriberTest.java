package com.delivery.backend.modules.telemetry;

import com.delivery.backend.modules.auth.Role;
import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.auth.UserRepository;
import com.delivery.backend.modules.delivery.DeliveryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MqttGpsSubscriberTest {

    private UserRepository users;
    private DeliveryService deliveries;
    private MqttGpsSubscriber subscriber;
    private UUID courierId;
    private UUID deliveryId;
    private User courier;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        deliveries = mock(DeliveryService.class);
        subscriber = new MqttGpsSubscriber(
                false, "tcp://localhost:1883", "test-client", MqttTopic.FILTER,
                "", "", "", users, deliveries);
        courierId = UUID.randomUUID();
        deliveryId = UUID.randomUUID();
        courier = new User("courier1@swift.com", "x", Role.LIVREUR);
        courier.setId(courierId);
    }

    @Test
    @DisplayName("a valid position message is routed into the shared GPS path as MQTT")
    void validMessageRoutesToDeliveryService() {
        when(users.findById(courierId)).thenReturn(Optional.of(courier));

        subscriber.handleMessage(
                MqttTopic.topicFor(courierId, deliveryId),
                "{\"latitude\":33.52,\"longitude\":-7.61,\"seq\":4}");

        verify(deliveries).updateCourierLocation(deliveryId, 33.52, -7.61, courier, "MQTT");
    }

    @Test
    @DisplayName("invalid topic, malformed payload or unknown courier are ignored without throwing")
    void invalidMessagesAreIgnored() {
        subscriber.handleMessage("swiftdeliver/v1/couriers/x/deliveries/y/position",
                "{\"latitude\":33.5,\"longitude\":-7.6}");
        subscriber.handleMessage(MqttTopic.topicFor(courierId, deliveryId), "not json");
        subscriber.handleMessage(MqttTopic.topicFor(courierId, deliveryId), "{\"latitude\":33.5}");
        when(users.findById(courierId)).thenReturn(Optional.empty());
        subscriber.handleMessage(MqttTopic.topicFor(courierId, deliveryId),
                "{\"latitude\":33.5,\"longitude\":-7.6}");

        verify(deliveries, never()).updateCourierLocation(any(), any(), any(), any(), anyString());
    }
}
