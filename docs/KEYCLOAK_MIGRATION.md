# QuickRide Keycloak migration

## Architecture

```mermaid
sequenceDiagram
    participant Browser
    participant BFF
    participant Keycloak
    participant Redis
    participant PostgreSQL
    Browser->>BFF: Navigate to OAuth2 authorization
    BFF-->>Browser: Redirect with state, nonce and S256 challenge
    Browser->>Keycloak: Authenticate
    Keycloak-->>Browser: Redirect with authorization code
    Browser->>BFF: Callback with code and state
    BFF->>Keycloak: Code, PKCE verifier, client authentication
    BFF->>PostgreSQL: Map validated issuer and subject to local ID
    BFF->>Redis: Persist session and authorized client
    BFF-->>Browser: Session cookie and redirect
    Browser->>BFF: Request with cookie and CSRF header
```

The backend continues to call its business services within the JVM. The frontend uses same-origin API, OIDC and STOMP URLs. Kafka ingestion persists locations and publishes to the authenticated driver's private destination and to riders on active rides with the driver.

## HTTP authorization

Paths in the matrix are backend paths. The frontend proxy adds `/api` for business endpoints, session reads and CSRF. OAuth redirects, browser logout and WebSocket upgrade retain their paths. Keycloak calls the back-channel endpoint directly over the internal network.

| Endpoints | Authorization |
|---|---|
| `GET /actuator/health`, `GET /csrf`, `/oauth2/authorization/keycloak`, `/login/oauth2/code/keycloak`, `POST /logout/connect/back-channel/keycloak` | Public entry points. Spring verifies the OAuth callback and Keycloak's back-channel logout token. |
| `GET /me`, `POST /logout`, `POST /onboarding/{rider,driver}` | Authenticated session. Mutations need CSRF. Onboarding fixes the profile type on the first transaction. |
| `POST /rides`, `POST /prices` | Rider. Price mutation requires ownership of the ride. |
| `PATCH /rides/{id}/complete` | Assigned driver. Row lock serializes completion and ACTIVE is required. |
| `GET /rides/{id}`, `GET /rides/status/{status}`, `GET /prices/{rideId}` | Rider or driver with a participant-scoped query. |
| `GET /rides/driver/{id}`, `GET /rides/rider/{id}` | Corresponding profile owner. |
| `GET /drivers/{id}` | Onboarded role. Returns driver name and availability summary only. |
| `GET /riders/{id}` | Rider owner or assigned driver on an active ride. |
| `GET, PUT /drivers/me`, `PATCH /drivers/me/availability`, `GET, PUT /riders/me` | Respective profile owner based on the session. |
| `POST /locations`, `GET /locations/driver/{id}`, `GET /locations/history/{id}` | Driver with matching profile. |
| `/ws/**` | Onboarded session and configured origin. STOMP CONNECT also needs CSRF. |
| Everything else | Denied. |

STOMP permits subscriptions to `/user/queue/driver-location`. The authenticated local user ID determines the broker destination. Client SEND, raw broker subscriptions and cross-user subscriptions are denied. Private messages are checked against the backing session when the outbound executor dequeues them. Quiet sockets are checked every second for session termination or imminent token expiry and must reconnect through a usable HTTP session.

## Compose and realm configuration

Compose starts Nginx, the BFF, application PostgreSQL, Redis, Kafka, Keycloak, and a separate PostgreSQL instance for Keycloak. It persists the two databases in `pgdata` and `identity`. Browsers reach Keycloak at `http://localhost:8180`. The BFF uses `http://keycloak:8080` for back-end token and JWK calls. Keycloak sends back-channel logout to `http://app:8080/logout/connect/back-channel/keycloak`.

The one-shot `configure` service waits for Keycloak and reconciles the `ridehailing` realm from `keycloak/realm.json` via `keycloak/configure.py`. The BFF waits for successful configuration. The job configures a confidential authorization-code client and a separate provisioning service account, with fine-grained permissions limited to Rider and Driver role mapping. Use `docker compose run --rm configure` to reapply it.

| Variable | Purpose |
|---|---|
| `DB_PASSWORD` | Application PostgreSQL password |
| `KC_DB_PASSWORD` | Keycloak PostgreSQL password |
| `KC_ADMIN_PASSWORD` | Bootstrap administrator password used by the configuration job |
| `BFF_SECRET`, `PROVISIONING_SECRET` | Distinct confidential client credentials |
| `VERIFY_EMAIL` | Enables Keycloak email verification and the BFF's verified-email check. Defaults to false in local Compose. |
| `SMTP_HOST`, `SMTP_FROM`, `SMTP_USER`, `SMTP_PASSWORD` | Mail server and credentials for Keycloak when SMTP is configured |

## Claims and storage

| Credential | Expected claims or contents | Storage and renewal |
|---|---|---|
| ID token | `iss`, `sub`, BFF `aud`, `nonce`, `iat`, `exp`, `sid`, optional identity claims, allowlisted `app_roles` | Server-side OIDC principal in Redis. Framework checks token through OIDC login. RP logout may send the browser an `id_token_hint` protocol parameter. |
| User access token | `iss`, `sub`, `azp`, `iat`, `exp`, `sid`, `jti`, scope and application roles | Separate per-session Redis key. Refresh starts 45 seconds before expiry on protected HTTP activity. Refreshed tokens must pass signature and claim validation. |
| Refresh token | Keycloak credential treated as opaque | Same Redis key as the access token. CAS coordinates concurrent requests and blocks writes after logout. No offline credentials. |
| Provisioning access token | Client-credentials service identity and issuer | In-memory cache under fixed application principal. The Keycloak authorization policy binds to the service account. |
| Logout token | `iss`, `aud`, `iat`, `jti`, `events` and `sid` or `sub` | Validated by Spring. Redis indexes match local sessions by issuer and provider session or subject. |

The Redis session idles out after 30 minutes. The explicit eight-hour ceiling is measured from BFF login. Idle authorized-client and logout index records can persist until their eight-hour TTL. Keep Redis private and restricted, enable authentication and TLS in deployed environments, and treat Redis backups as sensitive. The current serialization assumes trusted Redis data and matching application versions across replicas.

## Existing data and rollback

Back up and test upgrades against a copy of each database before production. Flyway baselines existing Hibernate-managed schemas at version 1. It adds the issuer/subject pair and onboarding state in version 2. Legacy IDs, password hashes, and relationships are retained. An existing email collision can block JIT provisioning. An administrator must verify ownership of the old account and the exact new issuer and subject. Confirm the original numeric ID, check that neither side is already linked, verify the single matching legacy profile, then schedule a reviewed account-link transaction and administrative role assignment. Never infer ownership from matching email. Require reauthentication and verify the linked profile against the original records.

Rollback requires a reviewed data plan. A pre-cutover database backup is required for a full rollback. New OIDC users have no local password and may carry nullable values that the previous application did not expect. Export or reconcile post-cutover changes before considering restoration. A rollback does not require dropping the added columns.

## Deployment and limitations

The Compose topology is for local development. Production needs HTTPS, a dedicated canonical Keycloak hostname, external secret storage, a private admin route, exact callback and logout allowlists, authenticated Redis, and SMTP with email verification enabled. Configure `APP_ORIGIN`, `KC_ISSUER`, `KC_INTERNAL`, `VERIFY_EMAIL`, and `COOKIE_SECURE` on the BFF and adapt the Compose values and versioned realm configuration to match. The repository's reconciliation job uses the development URLs from `keycloak/realm.json`. Keep the bootstrap administrator out of the BFF. Inspect the deployment's proxy logging so OAuth callback and logout queries are excluded.

Keycloak permissions limit the provisioning identity to mapping RIDER or DRIVER. The application serializes local profile selection, checks session eligibility and uses only the validated subject. Keycloak's user-resource permission covers users across the realm, so a stolen provisioner credential could affect application-role mappings outside the intended onboarding flow. Use a dedicated realm and protect the provisioner secret. Out-of-band changes can remain visible until the next bounded token revalidation. Local session invalidation does not revoke every issued token. An ambiguous refresh failure requires a new login after the renewal deadline. The Spring simple broker delivers within one application instance, and multiple replicas do not share Kafka-driven STOMP delivery.

## Implementation map

- `keycloak/realm.json` defines managed realm, role, scope and client settings. `configure.py` reconciles them. `check_permissions.py` and `smoke.py` exercise the live installation.
- `docker-compose.yml` wires the Keycloak server, persistent identity database, config job and app. `.env.example` lists deployment inputs.
- `V1__legacy_schema.sql` initializes new databases. `V2__oidc_identity.sql` adds stable identity links and onboarding state.
- `SecurityConfig` configures registrations, exact endpoint policy, PKCE, OIDC, CSRF and logout. `AuthController` exposes session metadata and onboarding.
- `IdentityService`, `User`, `UserRepository` and `AuthenticatedUser` handle local identity and authority mapping. `OnboardingService` and `ProvisioningClient` coordinate local profile state and restricted role assignment.
- `RedisAuthorizedClients`, `RedisOidcSessions` and `SessionValidation` handle rotation, shared logout and bounded revalidation.
- `RideRepository` and `RideServiceImpl` serialize completion and enforce ride ownership and state. `DriverController` exposes owner availability updates.
- `WebSocketConfig`, `DriverLocationController`, `DriverLocationServiceImpl`, `LocationRecipients` and `LocationConsumer` restrict location access and delivery.
- The frontend API client, auth provider, route guard, login and onboarding pages, logout form, Nginx and Vite proxies implement browser sessions. `locationSocket.ts` handles CSRF on STOMP CONNECT and private subscriptions.


## Deferred acceptance tests

This phase covers single-instance login, onboarding, Rider and Driver operations, private location delivery, and session invalidation. Multi-instance refresh coordination, concurrent refresh across replicas, distributed logout and socket closure, and logout during an in-flight refresh were deferred. Treat these deployment properties as unverified.

## Single-instance acceptance results

- Maven verify passed all 70 backend tests after adding the outbound WebSocket session check. The frontend passed 10 tests, type checking, and the production build.
- The live Compose smoke test passed on the final backend image. It exercised Keycloak login with S256, Rider and Driver onboarding, profile and availability checks, participant-scoped ride histories, ride completion and conflict handling, owned location history and Kafka-backed private delivery.
- The live test rejected anonymous and wrong-origin WebSocket handshakes, rejected STOMP CONNECT without CSRF, and checked that an unrelated driver received no private update. RP and Keycloak back-channel logout closed open sockets and invalidated the old cookies. After invalidating a Rider on an active ride, the test published another location and confirmed that only the remaining valid session received it.

## Manual single-instance check

Open http://localhost:3000 in two independent browser profiles. Register and sign in through Keycloak, onboard one Rider and one Driver, then confirm that each dashboard shows the matching profile. In each browser's developer console, use this helper to exercise the API through the same-origin proxy:

```js
async function tripApi(path, method = 'GET', body) {
  const headers = {};
  if (method !== 'GET') {
    const csrf = await fetch('/api/csrf').then(response => response.json());
    headers[csrf.headerName] = csrf.token;
    headers['Content-Type'] = 'application/json';
  }
  const response = await fetch('/api' + path, {
    method, headers, body: body === undefined ` undefined : JSON.stringify(body),
  });
  const text = await response.text();
  return { status: response.status, body: text ` JSON.parse(text) : null };
}
```

1. As Driver, run `await tripApi('/drivers/me')` and note the profile's numeric `id`.
2. As Rider, run `await tripApi('/rides', 'POST', { driverId: 1 })`, using that Driver ID. Note the returned ride ID.
3. With the ride active, send a location as Driver using `await tripApi('/locations', 'POST', { driverId: 1, latitude: 36, longitude: 3 })`. Confirm the Rider dashboard shows the update.
4. As Driver, run `await tripApi('/rides/1/complete', 'PATCH')` with the ride ID. Expect `200` and status `COMPLETED`. Repeating the action should return `409`.
5. Click **Log out**, then navigate to http://localhost:3000/api/me and expect `401`. To verify live logout with an open socket and a second active ride, see the live smoke test below.


## Live smoke tests

Run against an isolated Compose stack. These checks create test accounts and ride records.

- Run `docker compose run --rm configure python /config/check_permissions.py` to test provisioning permissions.
- Load `KC_ADMIN_PASSWORD` into the host process environment without echoing its value. Set `KC_ADMIN_BASE=http://localhost:8180` and run `python keycloak/smoke.py` from the repository root.
- For live STOMP and socket invalidation checks, install `websocket-client==1.9.0` and set `SMOKE_WEBSOCKET=1` before running the script. The optional `SMOKE_REFRESH_WAIT=260` check exercises a single-instance refresh window and does not cover the deferred replica scenarios.
