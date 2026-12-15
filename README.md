# QuickRide

QuickRide is a ride-hailing application with Rider and Driver profiles, ride requests and completion, price estimates, and live driver location updates. The backend is a modular monolith built with Java 21, Spring Boot, and Spring Security. The frontend uses React, TypeScript, and Vite. PostgreSQL stores business data, Redis backs sessions and recent locations, and Kafka carries location events.

## Architecture

```mermaid
flowchart LR
    Browser["React in the browser"] -->|"Same-origin API and STOMP"| Proxy["Nginx"]
    Proxy --> App["Spring Boot modular monolith and BFF"]
    Browser <-->|"OIDC redirects"| KC["Keycloak"]
    App <-->|"Code exchange and token renewal"| KC
    KC -->|"Back-channel logout"| App
    App -->|"Sessions and recent locations"| Redis["Redis"]
    App -->|"Profiles, rides and location history"| DB["Application PostgreSQL"]
    App <-->|"Location events"| Kafka["Kafka"]
    KC --> IdentityDB["Keycloak PostgreSQL"]
```

The browser signs in through Keycloak using the authorization code flow with PKCE. The backend-for-frontend (BFF) stores OAuth tokens server-side and authenticates browser requests with an HTTP-only session cookie. Mutations require CSRF protection, and the backend checks both role and resource ownership. The STOMP connection uses the same authenticated session and delivers location updates through private subscriptions.

## Run locally

1. Start Docker with Compose v2. In the repository root, populate an ignored `.env` using `.env.example`. Preserve any existing application database password. Set `DB_PASSWORD` and generate distinct values for `KC_DB_PASSWORD`, `KC_ADMIN_PASSWORD`, `BFF_SECRET`, and `PROVISIONING_SECRET`. The default local setup leaves email verification off. To enable it, set `VERIFY_EMAIL=true` and configure the SMTP fields.
2. Run these commands from the repository root.

   ```bash
   docker compose up --build -d
   docker compose ps -a
   curl http://localhost:8080/actuator/health
   ```

3. Wait for the `configure` job to exit successfully and for the backend health endpoint to report UP. Open [QuickRide](http://localhost:3000), select **Continue to sign in**, and use **Register** on the Keycloak page for a new account. Complete the Rider or Driver profile after signing in. Use **Log out** in QuickRide to end the session.

Compose starts Keycloak at `http://localhost:8180` and gives it a separate PostgreSQL database. The `configure` job applies the versioned realm, clients and role permissions automatically. To reapply the configuration, run `docker compose run --rm configure`.

## Verify the app

| Check | Command and recorded result |
|---|---|
| Backend | `mvn -B verify` from `backend` ` 70 tests passed |
| Frontend | `npm ci`, `npm test`, `npm run typecheck`, and `npm run build` from `frontend` ` 10 tests passed, type check and build passed |
| Live Compose | The smoke test passed for login, onboarding, ride ownership, private location delivery, and both logout paths on one backend instance. |

Multi-instance refresh coordination, distributed logout and socket closure, and logout during an in-flight refresh remain unverified. Compose is a local development setup.

- [Migration guide, endpoint authorization matrix, and manual and automated smoke tests](docs/KEYCLOAK_MIGRATION.md)
- [Spring Security OIDC, Redis session, token renewal, logout and STOMP internals](docs/SPRING_SECURITY_OAUTH2_INTERNALS.md)
- [Frontend development](frontend/README.md) and [CI coverage with SonarQube Cloud](docs/sonarqube.md)
