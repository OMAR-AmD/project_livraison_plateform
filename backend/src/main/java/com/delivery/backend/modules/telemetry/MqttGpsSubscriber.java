package com.delivery.backend.modules.telemetry;

import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.auth.UserRepository;
import com.delivery.backend.modules.delivery.DeliveryService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

/**
 * MQTT ingress for GPS telemetry (Mosquitto).
 *
 * <p>When {@code application.mqtt.enabled=true}, subscribes to the semantic
 * position topic filter and feeds every fix into the exact same
 * {@link DeliveryService#updateCourierLocation} path the HTTP endpoint uses —
 * so ownership, IN_TRANSIT state, Redis latest position, route breadcrumbs,
 * scoring, the score trail, the time-series store and alerts all behave the
 * same whichever transport delivered the fix.
 *
 * <p>Best-effort: a missing broker is logged and the HTTP path keeps working.
 */
@Component
public class MqttGpsSubscriber {

    private static final Logger log = LoggerFactory.getLogger(MqttGpsSubscriber.class);

    private final boolean enabled;
    private final String brokerUrl;
    private final String clientId;
    private final String topicFilter;
    private final String username;
    private final String password;
    private final String caCertPath;
    private final UserRepository users;
    private final DeliveryService deliveries;
    private final ObjectMapper mapper = new ObjectMapper();
    private MqttClient client;

    public MqttGpsSubscriber(
            @Value("${application.mqtt.enabled:false}") boolean enabled,
            @Value("${application.mqtt.broker-url:tcp://localhost:1883}") String brokerUrl,
            @Value("${application.mqtt.client-id:swiftdeliver-backend}") String clientId,
            @Value("${application.mqtt.topic-filter:" + MqttTopic.FILTER + "}") String topicFilter,
            @Value("${application.mqtt.username:}") String username,
            @Value("${application.mqtt.password:}") String password,
            @Value("${application.mqtt.ca-cert-path:}") String caCertPath,
            UserRepository users,
            DeliveryService deliveries) {
        this.enabled = enabled;
        this.brokerUrl = brokerUrl;
        this.clientId = clientId;
        this.topicFilter = topicFilter;
        this.username = username;
        this.password = password;
        this.caCertPath = caCertPath;
        this.users = users;
        this.deliveries = deliveries;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        if (!enabled) {
            return;
        }
        try {
            client = new MqttClient(brokerUrl, clientId, new MemoryPersistence());
            MqttConnectOptions options = new MqttConnectOptions();
            options.setAutomaticReconnect(true);
            options.setCleanSession(true);
            options.setConnectionTimeout(5);
            options.setKeepAliveInterval(30);
            if (username != null && !username.isBlank()) {
                options.setUserName(username);
                options.setPassword((password == null ? "" : password).toCharArray());
            }
            if (caCertPath != null && !caCertPath.isBlank()) {
                options.setSocketFactory(sslSocketFactory(caCertPath));
            }
            client.setCallback(new MqttCallbackExtended() {
                @Override
                public void connectComplete(boolean reconnect, String serverURI) {
                    try {
                        client.subscribe(topicFilter, 1);
                        log.info("MQTT GPS subscriber connected to {} (reconnect={}), subscribed to {}",
                                serverURI, reconnect, topicFilter);
                    } catch (Exception e) {
                        log.warn("MQTT subscribe failed: {}", e.toString());
                    }
                }

                @Override
                public void connectionLost(Throwable cause) {
                    log.warn("MQTT connection lost: {}", cause == null ? "unknown" : cause.toString());
                }

                @Override
                public void messageArrived(String topic, MqttMessage message) {
                    handleMessage(topic, new String(message.getPayload(), StandardCharsets.UTF_8));
                }

                @Override
                public void deliveryComplete(IMqttDeliveryToken token) {
                    // Subscriber only.
                }
            });
            client.connect(options);
            if (client.isConnected()) {
                client.subscribe(topicFilter, 1);
            }
        } catch (Exception e) {
            log.warn("MQTT GPS ingest unavailable ({}); the HTTP GPS path is unaffected", e.toString());
        }
    }

    @PreDestroy
    public void stop() {
        try {
            if (client != null && client.isConnected()) {
                client.disconnect();
            }
        } catch (Exception ignored) {
            // Closing best effort.
        }
    }

    /**
     * Trust store built from the PEM CA certificate that signed the Mosquitto
     * server certificate. No JKS file to ship: the CA is mounted as one file.
     */
    private static SSLSocketFactory sslSocketFactory(String caCertPath) throws Exception {
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        try (InputStream in = Files.newInputStream(Path.of(caCertPath))) {
            X509Certificate ca = (X509Certificate) cf.generateCertificate(in);
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            ks.setCertificateEntry("mosquitto-ca", ca);
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(
                    TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ks);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, tmf.getTrustManagers(), null);
            return context.getSocketFactory();
        }
    }

    /**
     * Feeds one MQTT message into the shared GPS path. Package-visible so the
     * topic -> courier -> update chain can be unit-tested without a broker.
     */
    void handleMessage(String topic, String payload) {
        try {
            var parsed = MqttTopic.parse(topic);
            if (parsed.isEmpty()) {
                log.debug("MQTT message ignored: unrecognised topic {}", topic);
                return;
            }
            JsonNode node = mapper.readTree(payload);
            if (node == null || !node.hasNonNull("latitude") || !node.hasNonNull("longitude")) {
                log.warn("MQTT fix ignored: payload lacks latitude/longitude on {}", topic);
                return;
            }
            MqttTopic.Parsed ids = parsed.get();
            User courier = users.findById(ids.courierId()).orElse(null);
            if (courier == null) {
                log.warn("MQTT fix ignored: unknown courier {} on {}", ids.courierId(), topic);
                return;
            }
            deliveries.updateCourierLocation(
                    ids.deliveryId(),
                    node.get("latitude").asDouble(),
                    node.get("longitude").asDouble(),
                    courier,
                    "MQTT");
        } catch (Exception e) {
            // A malformed message must never escape into the MQTT client thread.
            log.warn("MQTT fix ignored on {}: {}", topic, e.getMessage());
        }
    }
}
