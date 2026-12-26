package com.delivery.backend.config;

import com.delivery.backend.modules.auth.User;
import com.delivery.backend.modules.auth.UserRepository;
import com.delivery.backend.security.OidcRoleMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.Collection;

/**
 * Keycloak / OIDC resource-server mode, activated with
 * {@code OIDC_ENABLED=true} (see docs/operations/KEYCLOAK.md).
 *
 * <p>Bearer tokens are validated against Keycloak's JWKS and issuer; the JWT's
 * email claim is linked to the local {@code User} account so the existing
 * {@code @AuthenticationPrincipal User} controllers and the ABAC policy work
 * unchanged. Realm roles become Spring authorities; the URL role gate and
 * method-level ABAC still apply on top.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@ConditionalOnProperty(name = "application.security.oidc.enabled", havingValue = "true")
public class OidcSecurityConfig {

    @Value("${application.security.cors.allowed-origins:http://localhost:3000,http://localhost:3001,https://swiftdeliver-frontend.onrender.com}")
    private String allowedOrigins;

    private final UserRepository users;

    public OidcSecurityConfig(UserRepository users) {
        this.users = users;
    }

    @Bean
    public SecurityFilterChain oidcSecurityFilterChain(HttpSecurity http,
                                                       JwtDecoder jwtDecoder) throws Exception {
        http
            .headers(headers -> headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(
                        "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'"))
                .frameOptions(frame -> frame.deny())
                .referrerPolicy(referrer -> referrer.policy(
                        ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                .httpStrictTransportSecurity(hsts -> hsts
                        .includeSubDomains(true)
                        .maxAgeInSeconds(31_536_000)))
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/api/v1/health").permitAll()
                .requestMatchers("/api/v1/auth/logout").authenticated()
                .requestMatchers("/api/v1/auth/**").permitAll()
                .requestMatchers("/api/v1/client/**").hasRole("CLIENT")
                .requestMatchers("/api/v1/courier/**").hasRole("LIVREUR")
                .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt
                .decoder(jwtDecoder)
                .jwtAuthenticationConverter(this::convert)));
        return http.build();
    }

    /**
     * Converts a Keycloak JWT to an authentication whose principal is the local
     * {@link User}: controllers and the ABAC policy keep receiving a User.
     * Kept as a private method (not a bean) so Spring MVC does not mistake it
     * for a web conversion service converter.
     */
    private AbstractAuthenticationToken convert(Jwt jwt) {
        String email = jwt.getClaimAsString("email");
        if (email == null || email.isBlank()) {
            email = jwt.getClaimAsString("preferred_username");
        }
        User user = email == null ? null : users.findByEmail(email).orElse(null);
        if (user == null) {
            throw new BadCredentialsException(
                    "No local account is linked to OIDC identity " + email);
        }
        Collection<GrantedAuthority> authorities = OidcRoleMapper.authorities(jwt, user);
        return new UsernamePasswordAuthenticationToken(user, jwt, authorities);
    }

    @Bean
    public JwtDecoder jwtDecoder(
            @Value("${application.security.oidc.jwk-set-uri}") String jwkSetUri,
            @Value("${application.security.oidc.issuer-uri}") String issuerUri) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuerUri));
        return decoder;
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isBlank())
                .toList());
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS", "PATCH"));
        configuration.setAllowedHeaders(Arrays.asList("Authorization", "Content-Type", "Accept"));
        configuration.setExposedHeaders(Arrays.asList("Retry-After"));
        configuration.setAllowCredentials(false);
        configuration.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
