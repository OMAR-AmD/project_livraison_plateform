package com.delivery.backend.modules.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Public, non-secret OIDC configuration for the browser login page.
 *
 * <p>When OIDC mode is enabled the frontend shows "Sign in with Keycloak" and
 * runs the Authorization Code + PKCE flow against {@code issuer}. When disabled
 * it returns {@code enabled:false} and the local email/password form stays in
 * place. Nothing secret is exposed: issuer URL and public client id only.
 */
@RestController
@RequestMapping("/api/v1/auth")
public class OidcConfigController {

    private final boolean enabled;
    private final String issuer;
    private final String clientId;

    public OidcConfigController(
            @Value("${application.security.oidc.enabled:false}") boolean enabled,
            @Value("${application.security.oidc.issuer-uri:}") String issuer,
            @Value("${application.security.oidc.client-id:swiftdeliver-frontend}") String clientId) {
        this.enabled = enabled;
        this.issuer = issuer;
        this.clientId = clientId;
    }

    @GetMapping("/oidc-config")
    public Map<String, Object> config() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", enabled);
        if (enabled) {
            out.put("issuer", issuer);
            out.put("clientId", clientId);
        }
        return out;
    }
}
