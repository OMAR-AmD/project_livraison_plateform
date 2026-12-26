package com.delivery.backend.security;

import com.delivery.backend.modules.auth.User;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Maps a Keycloak/OIDC JWT to Spring Security authorities for the platform.
 *
 * <p>Keycloak puts realm roles in the {@code realm_access.roles} claim. Only the
 * three platform roles are accepted (anything else is ignored), so an IdP
 * misconfiguration cannot mint an unexpected authority. When the token carries
 * no recognised realm role, the local account's role attribute is used as a
 * fallback.
 */
public final class OidcRoleMapper {

    private static final Set<String> KNOWN_ROLES = Set.of("ADMIN", "LIVREUR", "CLIENT");

    private OidcRoleMapper() {
    }

    public static List<String> realmRoles(Jwt jwt) {
        if (jwt == null) {
            return List.of();
        }
        Map<String, Object> realmAccess = jwt.getClaimAsMap("realm_access");
        if (realmAccess == null) {
            return List.of();
        }
        Object raw = realmAccess.get("roles");
        if (!(raw instanceof Collection<?> roles)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (Object role : roles) {
            if (role != null) {
                out.add(role.toString());
            }
        }
        return out;
    }

    public static Collection<GrantedAuthority> authorities(Jwt jwt, User localUser) {
        Set<String> effective = new LinkedHashSet<>();
        for (String role : realmRoles(jwt)) {
            if (KNOWN_ROLES.contains(role)) {
                effective.add("ROLE_" + role);
            }
        }
        if (effective.isEmpty() && localUser != null && localUser.getRole() != null) {
            effective.add("ROLE_" + localUser.getRole().name());
        }
        List<GrantedAuthority> out = new ArrayList<>(effective.size());
        for (String authority : effective) {
            out.add(new SimpleGrantedAuthority(authority));
        }
        return out;
    }
}
