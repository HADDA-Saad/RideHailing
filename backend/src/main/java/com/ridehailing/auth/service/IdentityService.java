package com.ridehailing.auth.service;

import com.ridehailing.auth.model.Role;
import com.ridehailing.auth.repository.UserRepository;
import com.ridehailing.auth.security.AuthenticatedUser;
import com.ridehailing.driver.repository.DriverRepository;
import com.ridehailing.rider.repository.RiderRepository;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class IdentityService implements OAuth2UserService<OidcUserRequest, OidcUser> {
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final RiderRepository riders;
    private final DriverRepository drivers;
    private final boolean verifyEmail;
    private final OidcUserService delegate = new OidcUserService();

    public IdentityService(JdbcTemplate jdbc, UserRepository users, RiderRepository riders,
                           DriverRepository drivers, @Value("${VERIFY_EMAIL:true}") boolean verifyEmail) {
        this.jdbc = jdbc;
        this.users = users;
        this.riders = riders;
        this.drivers = drivers;
        this.verifyEmail = verifyEmail;
        delegate.setRetrieveUserInfo(request -> false);
    }

    @Override
    @Transactional
    public OidcUser loadUser(OidcUserRequest request) {
        OidcUser oidc = delegate.loadUser(request);
        String issuer = oidc.getIssuer().toString();
        String subject = oidc.getSubject();
        if (oidc.getEmail() == null || (verifyEmail && !Boolean.TRUE.equals(oidc.getEmailVerified()))) {
            throw rejected();
        }
        String email = oidc.getEmail().strip().toLowerCase(Locale.ROOT);
        try {
            jdbc.update("""
                INSERT INTO users (email, issuer, external_subject) VALUES (?, ?, ?)
                ON CONFLICT (issuer, external_subject) DO UPDATE SET email = EXCLUDED.email
                """, email, issuer, subject);
        } catch (DataIntegrityViolationException collision) {
            throw rejected();
        }
        var user = users.findByIssuerAndExternalSubject(issuer, subject).orElseThrow(IdentityService::rejected);
        var roles = applicationRoles(oidc.getIdToken().getClaimAsStringList("app_roles"));
        if (!valid(user.getId(), roles) && !(roles.size() == 1 && !user.isOnboardingComplete()
                && roles.contains(user.getRole()))) {
            throw rejected();
        }
        return new AuthenticatedUser(user.getId(),
                (user.isOnboardingComplete() ? roles : Set.<Role>of()).stream().map(role -> new SimpleGrantedAuthority("ROLE_" + role.name())).toList(),
                oidc.getIdToken());
    }

    public static Set<Role> applicationRoles(List<String> claims) {
        return Set.of(Role.DRIVER, Role.RIDER).stream()
                .filter(role -> claims != null && claims.contains(role.name())).collect(Collectors.toUnmodifiableSet());
    }

    @Transactional(readOnly = true)
    public boolean valid(Long id, Set<Role> roles) {
        var user = users.findById(id).orElse(null);
        if (user == null || roles.size() > 1) {
            return false;
        }
        if (roles.isEmpty()) {
            return !user.isOnboardingComplete();
        }
        return user.isOnboardingComplete() && roles.contains(user.getRole())
                && riders.findByUserId(id).isPresent() == (user.getRole() == Role.RIDER)
                && drivers.findByUserId(id).isPresent() == (user.getRole() == Role.DRIVER);
    }

    private static OAuth2AuthenticationException rejected() {
        return new OAuth2AuthenticationException(new OAuth2Error("identity_rejected"));
    }
}
