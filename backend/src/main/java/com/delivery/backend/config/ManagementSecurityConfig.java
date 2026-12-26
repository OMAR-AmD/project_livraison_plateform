package com.delivery.backend.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Actuator endpoints live on the separate management port
 * ({@code MANAGEMENT_PORT}, default 9090), published on host loopback only in
 * compose and not exposed by render.yaml. Prometheus scrapes and liveness
 * probes there cannot present a user JWT, so this chain - ordered before the
 * API chain in both local-JWT and OIDC modes - permits the actuator namespace
 * and nothing else. Exposure is limited to health, info and prometheus in
 * application.yml; every /api/** route stays guarded by the API chain.
 */
@Configuration
public class ManagementSecurityConfig {

    @Bean
    @Order(0)
    public SecurityFilterChain actuatorSecurityFilterChain(HttpSecurity http) throws Exception {
        http
            .securityMatcher("/actuator/**")
            .csrf(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
        return http.build();
    }
}
