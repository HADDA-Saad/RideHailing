package com.ridehailing.auth.config;

import com.ridehailing.auth.security.*;
import com.ridehailing.auth.service.IdentityService;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.*;
import org.springframework.security.oauth2.client.web.*;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration
@EnableMethodSecurity
@org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
public class SecurityConfig {
    @Bean
    ClientRegistrationRepository registrations(
            @Value("${quickride.origin}") String origin, @Value("${quickride.issuer}") String issuer,
            @Value("${quickride.keycloak}") String internal,
            @Value("${BFF_SECRET}") String bffSecret, @Value("${PROVISIONING_SECRET}") String serviceSecret) {
        String realm = internal + "/realms/ridehailing/protocol/openid-connect";
        var bff = ClientRegistration.withRegistrationId("keycloak")
                .clientId("ridehailing-bff").clientSecret(bffSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(origin + "/login/oauth2/code/keycloak").scope("openid", "profile", "email")
                .issuerUri(issuer).authorizationUri(issuer + "/protocol/openid-connect/auth")
                .tokenUri(realm + "/token").jwkSetUri(realm + "/certs")
                .providerConfigurationMetadata(java.util.Map.of("end_session_endpoint",
                        issuer + "/protocol/openid-connect/logout")).build();
        var provisioning = ClientRegistration.withRegistrationId("provisioning")
                .clientId("ridehailing-provisioning").clientSecret(serviceSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .tokenUri(realm + "/token").build();
        return new InMemoryClientRegistrationRepository(bff, provisioning);
    }

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, ClientRegistrationRepository registrations,
            IdentityService identities, RedisAuthorizedClients clients, SessionValidation validation, RedisOidcSessions oidcSessions,
            RestAuthenticationEntryPoint unauthorized, RestAccessDeniedHandler forbidden,
            @Value("${quickride.origin}") String origin) throws Exception {
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(registrations, "/oauth2/authorization");
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        var logout = new OidcClientInitiatedLogoutSuccessHandler(registrations);
        logout.setPostLogoutRedirectUri(origin + "/");
        http
            .requestCache(cache -> cache.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED))
            .csrf(csrf -> csrf.ignoringRequestMatchers(PathPatternRequestMatcher.withDefaults().matcher("/ws/**")))
            .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden))
            .oauth2Login(login -> login.loginPage("/login")
                    .authorizationEndpoint(endpoint -> endpoint.authorizationRequestResolver(resolver))
                    .authorizedClientRepository(clients)
                    .userInfoEndpoint(info -> info.oidcUserService(identities))
                    .oidcSessionRegistry(oidcSessions)
                    .successHandler((request, response, authentication) -> {
                        validation.loginSucceeded(request);
                        response.sendRedirect(origin + "/");
                    })
                    .failureUrl(origin + "/login?error=oidc"))
            .oauth2Client(client -> client.authorizedClientRepository(clients))
            .oidcLogout(oidc -> oidc.oidcSessionRegistry(oidcSessions).backChannel(back -> back.logoutHandler(validation::backChannelLogout)))
            .logout(out -> out.addLogoutHandler(validation::logout).logoutSuccessHandler(logout))
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers("/oauth2/authorization/keycloak", "/login/oauth2/code/keycloak",
                        "/logout/connect/back-channel/keycloak", "/actuator/health").permitAll()
                .requestMatchers(HttpMethod.GET, "/csrf").permitAll()
                .requestMatchers(HttpMethod.GET, "/me").authenticated()
                .requestMatchers(HttpMethod.POST, "/onboarding/rider", "/onboarding/driver", "/logout").authenticated()
                .requestMatchers(HttpMethod.POST, "/rides", "/prices").hasRole("RIDER")
                .requestMatchers(HttpMethod.PATCH, "/rides/*/complete", "/drivers/me/availability").hasRole("DRIVER")
                .requestMatchers(HttpMethod.POST, "/locations").hasRole("DRIVER")
                .requestMatchers(HttpMethod.GET, "/locations/history/*", "/locations/driver/*",
                        "/rides/driver/*", "/drivers/me").hasRole("DRIVER")
                .requestMatchers(HttpMethod.GET, "/rides/rider/*", "/riders/me").hasRole("RIDER")
                .requestMatchers(HttpMethod.PUT, "/drivers/me").hasRole("DRIVER")
                .requestMatchers(HttpMethod.PUT, "/riders/me").hasRole("RIDER")
                .requestMatchers(HttpMethod.GET, "/rides/*", "/rides/status/*", "/prices/*",
                        "/drivers/*", "/riders/*").hasAnyRole("RIDER", "DRIVER")
                .requestMatchers("/ws", "/ws/**").hasAnyRole("RIDER", "DRIVER")
                .anyRequest().denyAll())
            .addFilterBefore(validation.filter(), org.springframework.security.web.access.intercept.AuthorizationFilter.class);
        return http.build();
    }
}
