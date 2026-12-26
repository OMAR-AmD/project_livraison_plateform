# Keycloak / OIDC identity provider

The platform ships with its own local JWT auth (login, register, logout,
`tokenVersion` revocation). Keycloak can replace the **token issuer**: the
backend then validates Keycloak access tokens as an OAuth2 resource server
while keeping the same controllers and ABAC policy.

## What is in the repository

- `infra/keycloak/realm-swiftdeliver.json` — importable realm with roles
  `ADMIN`, `LIVREUR`, `CLIENT`, a public frontend client (`swiftdeliver-frontend`,
  PKCE, direct access grants for testing), a bearer-only backend client, and
  demo users (`admin@swift.com`, `courier1@swift.com`, `courier2@swift.com`,
  `client1@swift.com`, password `password123`).
- `docker-compose.yml` service `keycloak` (profile `keycloak`, not started by
  default), importing the realm on first start.

## Start Keycloak

```powershell
docker compose --profile keycloak up -d keycloak
# admin console: http://localhost:8081  (admin / admin, or KEYCLOAK_ADMIN_PASSWORD)
```

Get a token to test:

```powershell
curl -s -X POST "http://localhost:8081/realms/swiftdeliver/protocol/openid-connect/token" `
  -d "grant_type=password&client_id=swiftdeliver-frontend&username=admin@swift.com&password=password123"
```

## Enable OIDC on the backend

The backend chooses its security configuration from `OIDC_ENABLED`:

| Mode | `OIDC_ENABLED` | Active config |
|---|---|---|
| local JWT (default) | `false` / unset | `SecurityConfig` + `JwtAuthenticationFilter` |
| Keycloak resource server | `true` | `OidcSecurityConfig` (`oauth2ResourceServer().jwt(...)`) |

Set on the backend (compose already passes all three variables):

```dotenv
OIDC_ENABLED=true
OIDC_ISSUER_URI=http://localhost:8081/realms/swiftdeliver          # public issuer (the `iss` claim)
OIDC_JWK_SET_URI=http://keycloak:8080/realms/swiftdeliver/protocol/openid-connect/certs  # internal fetch
```

The split matters in Docker: the JWT contains the **public** issuer
(`localhost:8081` seen by the browser), while the backend container fetches
the JWKS from the **service name** `keycloak:8080`. `OidcSecurityConfig` builds
a `NimbusJwtDecoder` from the JWKS URI and validates the issuer claim.

## How a Keycloak token becomes a platform user

`OidcSecurityConfig.keycloakJwtConverter` maps a JWT to the local `User`:

1. Reads `email` (fallback `preferred_username`) from the token.
2. Looks up the local account by email (`UserRepository.findByEmail`). No
   local account → `BadCredentialsException` (401): Keycloak identifies, the
   platform still owns roles/ownership/ABAC attributes.
3. Authorities come from `realm_access.roles` (`ADMIN`/`LIVREUR`/`CLIENT` →
   `ROLE_*`, unknown roles ignored), falling back to the local role attribute
   when the token carries none (`OidcRoleMapper`, unit-tested).
4. The authentication principal is the local `User`, so `@AuthenticationPrincipal User`
   and `@PreAuthorize("@abac.can(...)")` keep working unchanged.

## Honest limits

- The **backend** integration (resource server, converter, realm, compose
  service) is implemented and unit-tested (`OidcRoleMapperTest`). The
  **frontend** still posts to the local `/api/v1/auth/login` in the default
  demo profile; a browser PKCE redirect flow against Keycloak is the remaining
  step for a full SSO demo. Tokens obtained from Keycloak's token endpoint can
  already call the API when `OIDC_ENABLED=true`.
- The realm is a development realm (`sslRequired: none`, demo passwords).
