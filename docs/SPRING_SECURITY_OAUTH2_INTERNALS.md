# Spring Security OAuth2 internals in QuickRide

The project uses Spring Boot 4.1.0, Spring Security 7.1.0, and Spring Session 4.1.0. The servlet application uses Java 21. The authentication implementation lives in the backend package `com.ridehailing.auth`.

## Login and the SecurityContext

1. `SecurityConfig.registrations` constructs an `InMemoryClientRegistrationRepository`. The browser-facing issuer and authorization URL use the canonical hostname. The server-side token and JWK URLs use Compose DNS. The registration contains the exact callback URI and `client_secret_basic` method.
2. `OAuth2AuthorizationRequestRedirectFilter` handles `/oauth2/authorization/keycloak`. `DefaultOAuth2AuthorizationRequestResolver` builds the request. `withPkce()` adds a random verifier and S256 challenge for this confidential client. Spring sends state and nonce, and the default `HttpSessionOAuth2AuthorizationRequestRepository` stores the pending request in the session.
3. `OAuth2LoginAuthenticationFilter` consumes the callback at `/login/oauth2/code/keycloak`. It looks up the pending request and checks state. The authentication manager delegates the OpenID request to `OidcAuthorizationCodeAuthenticationProvider`. Spring's authorization-code token client uses the verifier and confidential credentials to exchange the code. The OIDC provider validates the ID token with a registration-specific decoder, including signature, issuer, audience, timestamps and nonce.
4. The provider invokes `IdentityService.loadUser`, which delegates OIDC principal construction to `OidcUserService`. UserInfo retrieval is disabled because the app reads identity and roles from the validated ID token. The service upserts by issuer and subject. It checks the two allowlisted application roles against the local business profile and returns an `AuthenticatedUser`. Its principal name is the local user ID used by STOMP user destinations.
5. The login filter creates an `OAuth2AuthenticationToken`. Spring's session authentication strategy changes the session identifier and records OIDC login information. Spring then sets and saves the `SecurityContext`. Spring Session wraps the servlet session and persists it in Redis.
6. The login filter calls `RedisAuthorizedClients.saveAuthorizedClient` before session fixation protection. The repository stages the client in a request attribute. `SessionValidation.loginSucceeded` stores it under the resulting session ID after fixation protection and records the login timestamp.

## Authorized clients and renewal

`RedisAuthorizedClients` implements `OAuth2AuthorizedClientRepository`. Browser OAuth2 credentials are stored in a session-specific Redis record with an eight-hour limit. They stay out of the Redis HTTP session's write-back path. `SessionValidation` installs a `OncePerRequestFilter` ahead of `AuthorizationFilter`. It checks the absolute lifetime and consults the current authorized-client record.

`DefaultOAuth2AuthorizedClientManager` uses the `refreshToken` provider and `RestClientRefreshTokenTokenResponseClient`. The manager receives the current authorized client explicitly and uses no-op success and failure callbacks. The application must validate the response and publish it atomically. When renewal is due, Redis Lua replaces the current record with a unique in-flight marker. An overlapping request cannot reuse the same token. Only the owner of that marker can swap in the new pair. Logout deletes the record, which causes any later compare-and-set to fail. A lost, ambiguous response leaves the marker and requires reauthentication after the bounded wait period.

The Nimbus decoder checks the refreshed access token's signature, issuer and timestamps. `SessionValidation` checks `azp`, subject, session ID, and role snapshot. `IdentityService.valid` checks the current business profile. On `invalid_grant` the request invalidates the local session and returns 401. A renewal dependency error initially returns 503. The next decision depends on the state and deadline of the renewal marker.

`ProvisioningClient` owns a separate `AuthorizedClientServiceOAuth2AuthorizedClientManager`. It uses the `clientCredentials` provider, an application principal, and an in-memory authorized-client service. User refresh credentials cannot reach that manager.

## CSRF, sessions and logout

Spring's `CsrfFilter` uses an HTTP-session token repository and the default XOR request handler. The frontend obtains the masked value and header name from `AuthController.csrf`. The same resource supplies the form field name for POST `/logout`. Spring clears the CSRF token when it authenticates or logs out a session.

`LogoutFilter` invokes local logout handlers, including the authorized-client and OIDC registry cleanup, before `OidcClientInitiatedLogoutSuccessHandler` redirects. The redirect may contain an `id_token_hint` as an OIDC protocol parameter. The SPA does not fetch or parse it.

`OidcBackChannelLogoutFilter` verifies the logout request through the versioned Spring provider and decoder. `RedisOidcSessions` indexes session records by issuer, client, and provider sid or subject. `SessionValidation.backChannelLogout` calls Spring Session's repository directly to delete the matched session and independently deletes the authorized-client record. This path does not need to synthesize a browser cookie or trust a caller-supplied servlet session ID. See the framework logout guide for the default handler and the session cookie setting that applies to its loopback requests. [Spring Security OIDC logout](https://docs.spring.io/spring-security/reference/servlet/oauth2/login/logout.html)

## STOMP

`WebSocketConfig` inherits the authenticated servlet principal and captures the Spring Session ID during handshake. `EnableWebSocketSecurity` installs `SecurityContextChannelInterceptor`, `CsrfChannelInterceptor` and `AuthorizationChannelInterceptor`. The authorization manager permits CONNECT for an onboarded role and one private user subscription. It denies SEND and other subscriptions. `LocationConsumer` resolves recipients via `LocationRecipients` and sends to local principal names using `convertAndSendToUser`. The transport decorator checks the backing session on inbound messages and closes stale transports. The outbound executor checks the session again before it delivers private messages. The scheduled check closes invalid quiet connections. A socket cannot refresh OAuth credentials on its own.

See the [endpoint authorization matrix and deployment limits](KEYCLOAK_MIGRATION.md#http-authorization) for the externally visible policy and acceptance scope.

## Boot and application configuration

Boot auto-configures the servlet container, Spring MVC, JDBC, Flyway, Redis connections, the Spring Session filter and infrastructure, Kafka and JPA. The explicit registrations and servlet security filter chain define the provider endpoints, application authorization, login behavior and logout behavior. The application constructs its two token managers explicitly, so renewal and service token acquisition have separate identities, providers and storage.
