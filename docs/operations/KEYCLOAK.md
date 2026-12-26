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

## Browser PKCE flow (implemented)

When the backend runs with `OIDC_ENABLED=true` it exposes the public
`GET /api/v1/auth/oidc-config` (`{enabled, issuer, clientId}`). The login page
then replaces the local password form with **"Sign in with Keycloak"**:

1. the browser generates a PKCE `code_verifier` and its S256 `code_challenge`
   plus a `state` (Web Crypto) and keeps them in `sessionStorage`;
2. it redirects to `${issuer}/protocol/openid-connect/auth` (public client
   `swiftdeliver-frontend`, scope `openid email profile`);
3. `/auth/callback` checks `state`, exchanges the code at the issuer token
   endpoint with the verifier, stores the access token and hydrates the local
   profile from `/users/me` (the backend validates the Keycloak JWT and links it
   to the local account by email).

When OIDC is disabled the endpoint answers `{enabled:false}` and the original
local login form is unchanged.

The frontend CSP allows the browser token exchange by adding the Keycloak
origin to `connect-src` (`OIDC_ORIGIN`, default `http://localhost:8081`
passed as a frontend build arg in `docker-compose.yml`). Override it when the
identity provider runs on another origin.

## Logout (RP-initiated)

The callback also stores the `id_token` and issuer. "Sign out" then calls
Keycloak's `end_session_endpoint` with `id_token_hint` and
`post_logout_redirect_uri=http://localhost:3000/login` (registered in the
realm client attribute `post.logout.redirect.uris`), which ends the Keycloak
SSO session and returns to the login page. Local JWT sessions keep the
`tokenVersion` revocation path.

Verified live with Playwright against Keycloak 26 + the local stack: PKCE
authorize (`S256`), login as `admin@swift.com`, dashboard, click "Sign out" →
browser calls Keycloak logout with `id_token_hint`, `client_id` and
`post_logout_redirect_uri=http://localhost:3000/login`, lands back on `/login`
with local storage cleared, and clicking Keycloak sign-in again shows the
Keycloak login form (the SSO session really ended).

## Honest limits

- The realm is a development realm (`sslRequired: none`, demo passwords) and
  the demo redirect URIs are `http://localhost:*`.
- There is no silent refresh-token renewal in the SPA; when the access token
  expires the user signs in again.
