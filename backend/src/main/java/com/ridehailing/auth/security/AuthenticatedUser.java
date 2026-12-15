package com.ridehailing.auth.security;

import java.util.Collection;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

public final class AuthenticatedUser extends DefaultOidcUser {
    private final Long userId;

    public AuthenticatedUser(Long userId, Collection<? extends GrantedAuthority> authorities, OidcIdToken idToken) {
        super(authorities, idToken);
        this.userId = userId;
    }

    public Long userId() { return userId; }

    @Override
    public String getName() { return userId.toString(); }
}
