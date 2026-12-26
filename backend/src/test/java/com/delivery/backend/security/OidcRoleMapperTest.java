package com.delivery.backend.security;

import com.delivery.backend.modules.auth.Role;
import com.delivery.backend.modules.auth.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OidcRoleMapperTest {

    private static Jwt jwtWithRoles(List<String> roles) {
        Jwt.Builder builder = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .claim("email", "user@swift.com");
        if (roles != null) {
            builder.claim("realm_access", Map.of("roles", roles));
        }
        return builder.build();
    }

    @Test
    @DisplayName("Keycloak realm roles become ROLE_ authorities, unknown roles ignored")
    void realmRolesBecomeAuthorities() {
        List<String> names = OidcRoleMapper.authorities(
                        jwtWithRoles(List.of("ADMIN", "offline_access", "uma_authorization")), null)
                .stream().map(GrantedAuthority::getAuthority).toList();
        assertEquals(List.of("ROLE_ADMIN"), names);
    }

    @Test
    @DisplayName("when the token carries no known realm role, the local account role is the fallback")
    void fallbackToLocalRole() {
        User local = new User("user@swift.com", "x", Role.LIVREUR);
        List<String> names = OidcRoleMapper.authorities(jwtWithRoles(null), local)
                .stream().map(GrantedAuthority::getAuthority).toList();
        assertTrue(names.contains("ROLE_LIVREUR"));
    }
}
