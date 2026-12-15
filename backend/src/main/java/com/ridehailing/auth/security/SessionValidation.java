package com.ridehailing.auth.security;

import com.ridehailing.auth.service.IdentityService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.*;
import org.springframework.security.oauth2.client.endpoint.RestClientRefreshTokenTokenResponseClient;
import org.springframework.security.oauth2.client.oidc.authentication.logout.OidcLogoutToken;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.session.SessionRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class SessionValidation {
    private static final Duration SKEW = Duration.ofSeconds(45);
    private static final String LOGIN_TIME = SessionValidation.class.getName();
    private final RedisAuthorizedClients clients;
    private final RedisOidcSessions oidcSessions;
    private final SessionRepository<?> sessions;
    private final IdentityService identities;
    private final DefaultOAuth2AuthorizedClientManager manager;
    private final JwtDecoder decoder;

    public SessionValidation(RedisAuthorizedClients clients, RedisOidcSessions oidcSessions,
            SessionRepository<?> sessions, IdentityService identities, ClientRegistrationRepository registrations,
            @Value("${quickride.issuer}") String issuer) {
        this.clients = clients;
        this.oidcSessions = oidcSessions;
        this.sessions = sessions;
        this.identities = identities;
        this.manager = new DefaultOAuth2AuthorizedClientManager(registrations, clients);
        var tokenClient = new RestClientRefreshTokenTokenResponseClient();
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        var rest = RestClient.builder().requestFactory(factory)
                .messageConverters(converters -> {
                    converters.clear();
                    converters.add(new org.springframework.http.converter.FormHttpMessageConverter());
                    converters.add(new org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter());
                })
                .defaultStatusHandler(new org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler()).build();
        tokenClient.setRestClient(rest);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .refreshToken(refresh -> refresh.clockSkew(SKEW).accessTokenResponseClient(tokenClient)).build());
        manager.setAuthorizationSuccessHandler((client, principal, attributes) -> {});
        manager.setAuthorizationFailureHandler((error, principal, attributes) -> {});
        var registration = registrations.findByRegistrationId("keycloak");
        var jwt = NimbusJwtDecoder.withJwkSetUri(registration.getProviderDetails().getJwkSetUri()).restOperations(
                new org.springframework.web.client.RestTemplate(factory)).build();
        jwt.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        decoder = jwt;
    }

    public void loginSucceeded(HttpServletRequest request) {
        request.getSession().setAttribute(LOGIN_TIME, Instant.now());
        clients.loginSucceeded(request);
    }

    public void logout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        var session = request.getSession(false);
        if (session != null) {
            clients.delete(session.getId());
            oidcSessions.removeSessionInformation(session.getId());
        }
    }

    public void backChannelLogout(HttpServletRequest request, HttpServletResponse response, Authentication authentication) {
        for (var info : oidcSessions.removeSessionInformation((OidcLogoutToken) authentication.getPrincipal())) {
            String id = info.getSessionId();
            clients.delete(id);
            sessions.deleteById(id);
            oidcSessions.removeSessionInformation(id);
        }
    }

    public boolean usableForSocket(String id) {
        var session = sessions.findById(id);
        var client = (OAuth2AuthorizedClient) RedisAuthorizedClients.decode(clients.read(id));
        return session != null && session.<Instant>getAttribute(LOGIN_TIME) != null
                && Instant.now().isBefore(session.<Instant>getAttribute(LOGIN_TIME).plus(RedisAuthorizedClients.MAX_AGE))
                && client != null && client.getAccessToken().getExpiresAt().isAfter(Instant.now().plus(SKEW));
    }

    public OncePerRequestFilter filter() {
        return new OncePerRequestFilter() {
            @Override
            protected boolean shouldNotFilter(HttpServletRequest request) {
                String path = request.getServletPath();
                return path.equals("/csrf") || path.equals("/logout") || path.equals("/actuator/health")
                        || path.startsWith("/login/") || path.startsWith("/oauth2/")
                        || path.startsWith("/logout/connect/");
            }

            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
                    try {
                        validate(request, response, auth, user);
                    } catch (Expired expired) {
                        logout(request, response, auth);
                        new SecurityContextLogoutHandler().logout(request, response, auth);
                        ProblemDetailWriter.write(response, request.getRequestURI(), HttpStatus.UNAUTHORIZED,
                                "Unauthorized", "Sign in again to continue");
                        return;
                    } catch (Unavailable | DataAccessException outage) {
                        ProblemDetailWriter.write(response, request.getRequestURI(), HttpStatus.SERVICE_UNAVAILABLE,
                                "Service unavailable", "Session validation temporarily unavailable");
                        return;
                    }
                }
                chain.doFilter(request, response);
            }
        };
    }

    private void validate(HttpServletRequest request, HttpServletResponse response,
                          Authentication auth, AuthenticatedUser user) {
        var session = request.getSession(false);
        Instant started = session == null ? null : (Instant) session.getAttribute(LOGIN_TIME);
        if (started == null || !Instant.now().isBefore(started.plus(RedisAuthorizedClients.MAX_AGE))) {
            throw new Expired();
        }
        String id = session.getId();
        for (int attempt = 0; attempt < 20; attempt++) {
            String stored = clients.read(id);
            if (stored == null) {
                throw new Expired();
            }
            if (stored.startsWith("pending:")) {
                long deadline = Long.parseLong(stored.split(":", 3)[1]);
                if (System.currentTimeMillis() >= deadline) {
                    throw new Expired();
                }
                waitForRefresh();
                continue;
            }
            var old = (OAuth2AuthorizedClient) RedisAuthorizedClients.decode(stored);
            if (old.getAccessToken().getExpiresAt().isAfter(Instant.now().plus(SKEW))) {
                return;
            }
            String marker = "pending:" + Instant.now().plusSeconds(15).toEpochMilli() + ":" + UUID.randomUUID();
            if (!clients.replace(id, stored, marker)) {
                continue;
            }
            try {
                var renewed = manager.authorize(OAuth2AuthorizeRequest.withAuthorizedClient(old).principal(auth)
                        .attribute(HttpServletRequest.class.getName(), request)
                        .attribute(HttpServletResponse.class.getName(), response).build());
                if (renewed == null || renewed.getRefreshToken() == null || old.getRefreshToken() == null
                        || renewed.getRefreshToken().getTokenValue().equals(old.getRefreshToken().getTokenValue())) {
                    throw new Expired();
                }
                var token = decoder.decode(renewed.getAccessToken().getTokenValue());
                var currentRoles = IdentityService.applicationRoles(token.getClaimAsStringList("app_roles"));
                if (!Objects.equals(token.getSubject(), user.getSubject())
                        || !"ridehailing-bff".equals(token.getClaimAsString("azp"))
                        || !Objects.equals(token.getClaimAsString("sid"), user.getIdToken().getClaimAsString("sid"))
                        || !currentRoles.equals(IdentityService.applicationRoles(user.getIdToken().getClaimAsStringList("app_roles")))
                        || !identities.valid(user.userId(), currentRoles)
                        || !clients.replace(id, marker, RedisAuthorizedClients.encode(renewed))) {
                    throw new Expired();
                }
                return;
            } catch (OAuth2AuthorizationException failure) {
                if ("invalid_grant".equals(failure.getError().getErrorCode())) {
                    throw new Expired();
                }
                // The request outcome can be ambiguous. Do not retry a possibly rotated token.
                throw new Unavailable();
            } catch (BadJwtException invalid) {
                throw new Expired();
            } catch (JwtException unavailable) {
                throw new Unavailable();
            }
        }
        throw new Unavailable();
    }

    private void waitForRefresh() {
        try {
            Thread.sleep(75);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new Unavailable();
        }
    }

    private static class Expired extends RuntimeException {}
    private static class Unavailable extends RuntimeException {}
}
