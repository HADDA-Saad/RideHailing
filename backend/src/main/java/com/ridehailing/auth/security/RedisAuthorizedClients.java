package com.ridehailing.auth.security;

import jakarta.servlet.http.*;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.stereotype.Component;
import org.springframework.util.SerializationUtils;

@Component
public class RedisAuthorizedClients implements OAuth2AuthorizedClientRepository {
    private static final String PENDING = RedisAuthorizedClients.class.getName();
    static final Duration MAX_AGE = Duration.ofHours(8);
    private final StringRedisTemplate redis;

    public RedisAuthorizedClients(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String registration, Authentication principal,
            HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null || !"keycloak".equals(registration)) {
            return null;
        }
        @SuppressWarnings("unchecked")
        T client = (T) decode(read(session.getId()));
        return client;
    }

    @Override
    public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
            HttpServletRequest request, HttpServletResponse response) {
        if (!"keycloak".equals(client.getClientRegistration().getRegistrationId())) {
            throw new IllegalArgumentException("Browser client required");
        }
        request.setAttribute(PENDING, client);
    }

    public void loginSucceeded(HttpServletRequest request) {
        var client = (OAuth2AuthorizedClient) request.getAttribute(PENDING);
        var session = request.getSession();
        if (client == null || !Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(session.getId()), encode(client), MAX_AGE))) {
            throw new IllegalStateException("Unable to establish authorized client");
        }
    }

    @Override
    public void removeAuthorizedClient(String registration, Authentication principal,
            HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            delete(session.getId());
        }
    }

    String read(String id) { return redis.opsForValue().get(key(id)); }

    void delete(String id) { redis.delete(key(id)); }

    // An in-flight marker has no refresh token. A crashed refresh cannot be repeated with the old token.
    boolean replace(String id, String expected, String value) {
        var script = new DefaultRedisScript<Long>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[1], ARGV[2], 'KEEPTTL')
            return 1
            """, Long.class);
        return Long.valueOf(1).equals(redis.execute(script, List.of(key(id)), expected, value));
    }

    static String encode(Object value) {
        return Base64.getEncoder().encodeToString(SerializationUtils.serialize(value));
    }

    @SuppressWarnings("deprecation")
    static Object decode(String value) {
        return value == null || value.startsWith("pending:") ? null
                : SerializationUtils.deserialize(Base64.getDecoder().decode(value));
    }

    private String key(String id) { return "quickride:authorized-client:" + id; }
}
