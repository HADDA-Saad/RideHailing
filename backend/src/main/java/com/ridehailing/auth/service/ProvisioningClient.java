package com.ridehailing.auth.service;

import com.ridehailing.auth.model.Role;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.client.*;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ProvisioningClient {
    private final AuthorizedClientServiceOAuth2AuthorizedClientManager manager;
    private final RestClient admin;
    private final UsernamePasswordAuthenticationToken service = UsernamePasswordAuthenticationToken
            .authenticated("quickride-provisioning", null, List.of());

    public ProvisioningClient(ClientRegistrationRepository registrations, @Value("${quickride.keycloak}") String base) {
        manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations,
                new InMemoryOAuth2AuthorizedClientService(registrations));
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder().clientCredentials().build());
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        admin = RestClient.builder().baseUrl(base + "/admin/realms/ridehailing").requestFactory(factory).build();
    }

    public void assign(String subject, Role role) {
        try {
            var client = manager.authorize(OAuth2AuthorizeRequest.withClientRegistrationId("provisioning")
                    .principal(service).build());
            if (client == null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
            }
            String access = client.getAccessToken().getTokenValue();
            var assigned = admin.get().uri("/users/{id}/role-mappings/realm", subject)
                    .headers(headers -> headers.setBearerAuth(access)).retrieve()
                    .body(new ParameterizedTypeReference<List<RoleMapping>>() {});
            if (assigned != null && assigned.stream().anyMatch(item ->
                    (item.name().equals("RIDER") || item.name().equals("DRIVER")) && !item.name().equals(role.name()))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "An incompatible role is assigned");
            }
            if (assigned != null && assigned.stream().anyMatch(item -> item.name().equals(role.name()))) {
                return;
            }
            var available = admin.get().uri("/users/{id}/role-mappings/realm/available", subject)
                    .headers(headers -> headers.setBearerAuth(access)).retrieve()
                    .body(new ParameterizedTypeReference<List<RoleMapping>>() {});
            var mapping = available == null ? null : available.stream()
                    .filter(item -> item.name().equals(role.name())).findFirst().orElse(null);
            if (mapping == null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Application role unavailable");
            }
            admin.post().uri("/users/{id}/role-mappings/realm", subject)
                    .headers(headers -> headers.setBearerAuth(access))
                    .body(List.of(mapping)).retrieve().toBodilessEntity();
        } catch (OAuth2AuthorizationException | RestClientException failure) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Role assignment unavailable");
        }
    }

    public record RoleMapping(String id, String name) {}
}
