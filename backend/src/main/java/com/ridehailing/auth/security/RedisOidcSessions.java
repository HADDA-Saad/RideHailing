package com.ridehailing.auth.security;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.client.oidc.session.*;
import org.springframework.security.oauth2.client.oidc.authentication.logout.OidcLogoutToken;
import org.springframework.stereotype.Component;

@Component
public class RedisOidcSessions implements OidcSessionRegistry {
    private final StringRedisTemplate redis;

    public RedisOidcSessions(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void saveSessionInformation(OidcSessionInformation info) {
        var token = info.getPrincipal().getIdToken();
        String id = info.getSessionId();
        redis.opsForValue().set(record(id), RedisAuthorizedClients.encode(info), RedisAuthorizedClients.MAX_AGE);
        index(key(token.getIssuer().toString(), "sub", token.getSubject()), id);
        String sid = token.getClaimAsString("sid");
        if (sid != null) {
            index(key(token.getIssuer().toString(), "sid", sid), id);
        }
    }

    private void index(String key, String id) {
        long now = System.currentTimeMillis();
        var index = redis.opsForZSet();
        index.removeRangeByScore(key, 0, now);
        index.add(key, id, now + RedisAuthorizedClients.MAX_AGE.toMillis());
        redis.expire(key, RedisAuthorizedClients.MAX_AGE);
    }

    @Override
    public OidcSessionInformation removeSessionInformation(String id) {
        var info = (OidcSessionInformation) RedisAuthorizedClients.decode(redis.opsForValue().getAndDelete(record(id)));
        if (info != null) {
            var token = info.getPrincipal().getIdToken();
            redis.opsForZSet().remove(key(token.getIssuer().toString(), "sub", token.getSubject()), id);
            var sid = token.getClaimAsString("sid");
            if (sid != null) {
                redis.opsForZSet().remove(key(token.getIssuer().toString(), "sid", sid), id);
            }
        }
        return info;
    }

    @Override
    public Iterable<OidcSessionInformation> removeSessionInformation(OidcLogoutToken logout) {
        String issuer = logout.getIssuer().toString();
        String sid = logout.getSessionId();
        String index = key(issuer, sid == null ? "sub" : "sid", sid == null ? logout.getSubject() : sid);
        var ids = redis.opsForZSet().rangeByScore(index, System.currentTimeMillis(), Double.POSITIVE_INFINITY);
        List<OidcSessionInformation> result = new ArrayList<>();
        if (ids != null) {
            for (String id : ids) {
                var info = (OidcSessionInformation) RedisAuthorizedClients.decode(redis.opsForValue().get(record(id)));
                if (info == null) {
                    redis.opsForZSet().remove(index, id);
                    continue;
                }
                var token = info.getPrincipal().getIdToken();
                if (token.getIssuedAt().isAfter(logout.getIssuedAt())
                        || token.getAudience().stream().noneMatch(logout.getAudience()::contains)
                        || (logout.getSubject() != null && !Objects.equals(logout.getSubject(), token.getSubject()))
                        || (sid != null && !Objects.equals(sid, token.getClaimAsString("sid")))) {
                    continue;
                }
                result.add(info);
            }
        }
        return result;
    }

    private String record(String id) { return "quickride:oidc:session:" + id; }

    private String key(String issuer, String claim, String value) {
        return "quickride:oidc:ridehailing-bff:" + issuer + ":" + claim + ":" + value;
    }
}
