# QuickRide frontend

The React and TypeScript SPA displays Rider and Driver profiles and subscribes to private driver location updates. Keycloak hosts registration and sign-in. The Spring Boot BFF manages the session and tokens.

## Run locally

The [repository setup](../README.md#run-locally) serves the frontend at `http://localhost:3000` through Nginx. For Vite hot reload, run the backend with `APP_ORIGIN=http://localhost:5173`. The provided Compose file fixes the backend origin at port 3000, so set the port 5173 value in a local Compose override or when running the backend directly. Use `localhost` consistently. The realm configuration already allows the Vite callback and logout redirect. The backend must also be reachable by Keycloak at the configured back-channel logout URL.

```bash
npm ci
npm run dev
```

Open `http://localhost:5173`. The API base is `/api` on the current origin. Both Vite and Nginx strip the first `/api` prefix before forwarding to the BFF. No frontend environment file is needed to configure the API base.

## Browser flow

| Browser endpoint | Purpose |
|---|---|
| `/oauth2/authorization/keycloak` | Navigate to Keycloak via the BFF. New accounts use Keycloak registration. |
| `/login/oauth2/code/keycloak` | BFF callback after Keycloak sign-in. |
| `GET /api/me` | Read the current session and onboarding state. |
| `GET /api/csrf` | Read the CSRF token and names used for requests and logout. |
| `POST /api/onboarding/rider` or `/api/onboarding/driver` | Submit a profile and re-enter the sign-in flow to establish the selected role. |
| `POST /logout` | Send a CSRF-protected browser form. The BFF invalidates the session and redirects through Keycloak logout. |
| `/ws/websocket` | Connect using the session cookie and a CSRF header on STOMP CONNECT. Subscribe to `/user/queue/driver-location`. |

`AuthProvider` loads the session from `/api/me`. `httpClient` sends cookies and obtains CSRF headers for mutations. `sessionStore.ts` removes obsolete keys left by earlier releases. When the server closes an invalid or expired socket, the dashboard can reconnect after checking the HTTP session. See the [endpoint authorization matrix](../docs/KEYCLOAK_MIGRATION.md#http-authorization).

## Checks

Run `npm test`, `npm run typecheck`, and `npm run build`. The migration validation recorded 10 passing frontend tests and a successful type check and build. Use the [live smoke test](../docs/KEYCLOAK_MIGRATION.md#live-smoke-tests) to exercise browser-facing flows with Keycloak, Redis, Kafka, and the BFF.
