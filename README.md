# QuickRide

QuickRide is a Java 21 and Spring Boot modular monolith with a React frontend. PostgreSQL stores business data, Redis stores sessions and latest locations, Kafka transports location events, and Keycloak manages identity.

## Start the development stack

1. Populate the keys in `.env.example` in your local `.env`. Preserve any existing database credential. Use distinct randomly generated values for `KC_DB_PASSWORD`, `KC_ADMIN_PASSWORD`, `BFF_SECRET`, and `PROVISIONING_SECRET`. Keep the file private.
2. Run `docker compose up --build -d` from the repository root.
3. Wait for `docker compose ps -a` to show that `configure` exited with status 0. Check backend readiness with `curl http://localhost:8080/actuator/health`.
4. Open `http://localhost:3000`. Continue to Keycloak, register, and choose a Rider or Driver profile. Use separate accounts to exercise role-specific behavior. Sign-in uses the canonical development issuer `http://localhost:8180/realms/ridehailing`.

The setup job can be rerun with `docker compose run --rm configure`. It reconciles the managed clients, scope, roles and permissions. Keycloak has its own PostgreSQL database. Keep Compose volumes and database backups when upgrading or rolling back.

To run Vite separately, set `APP_ORIGIN=http://localhost:5173` for the backend and run `npm ci` and `npm run dev` in `frontend`. Keep localhost for the browser and proxy settings in this mode.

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
    method, headers, body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await response.text();
  return { status: response.status, body: text ? JSON.parse(text) : null };
}
```

1. As Driver, run `await tripApi('/drivers/me')` and note the profile's numeric `id`.
2. As Rider, run `await tripApi('/rides', 'POST', { driverId: 1 })`, using that Driver ID. Note the returned ride ID.
3. With the ride active, send a location as Driver using `await tripApi('/locations', 'POST', { driverId: 1, latitude: 36, longitude: 3 })`. Confirm the Rider dashboard shows the update.
4. As Driver, run `await tripApi('/rides/1/complete', 'PATCH')` with the ride ID. Expect `200` and status `COMPLETED`. Repeating the action should return `409`.
5. Click **Log out**, then navigate to http://localhost:3000/api/me and expect `401`. To verify live logout with an open socket and a second active ride, use the smoke command below.

## Tests

- Run `mvn -B verify` from `backend`.
- Run `npm ci`, `npm test`, `npm run typecheck`, and `npm run build` from `frontend`.
- On an isolated development stack, run `docker compose run --rm configure python /config/check_permissions.py`.
- From the repository root, load `KC_ADMIN_PASSWORD` into the process environment without echoing it. Set `KC_ADMIN_BASE=http://localhost:8180` and run `python keycloak/smoke.py`. This script creates test accounts and ride records. For live WebSockets, install `websocket-client==1.9.0` and set `SMOKE_WEBSOCKET=1`. Set `SMOKE_REFRESH_WAIT=260` to exercise concurrent renewal with the development token lifetime.

See [Keycloak migration](docs/KEYCLOAK_MIGRATION.md) for endpoint policy, storage, data migration, and deployment considerations. See [Spring Security OAuth2 internals](docs/SPRING_SECURITY_OAUTH2_INTERNALS.md) for the filter and provider walkthrough.
