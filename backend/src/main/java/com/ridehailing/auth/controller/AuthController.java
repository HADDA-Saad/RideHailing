package com.ridehailing.auth.controller;

import com.ridehailing.auth.model.Role;
import com.ridehailing.auth.security.AuthenticatedUser;
import com.ridehailing.auth.security.SessionValidation;
import com.ridehailing.auth.service.OnboardingService;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
public class AuthController {
    private final OnboardingService onboarding;
    private final SessionValidation sessions;

    public AuthController(OnboardingService onboarding, SessionValidation sessions) {
        this.onboarding = onboarding;
        this.sessions = sessions;
    }

    @GetMapping("/csrf")
    public ResponseEntity<CsrfMetadata> csrf(CsrfToken token) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new CsrfMetadata(token.getHeaderName(), token.getParameterName(), token.getToken()));
    }

    @GetMapping("/me")
    public ResponseEntity<SessionUser> me(@AuthenticationPrincipal AuthenticatedUser user) {
        Role role = user.getAuthorities().stream().findFirst()
                .map(authority -> Role.valueOf(authority.getAuthority().substring(5))).orElse(null);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new SessionUser(user.userId(), user.getEmail(), role, role != null));
    }

    @PostMapping({"/onboarding/rider", "/onboarding/driver"})
    public ResponseEntity<Void> onboard(@Valid @RequestBody Profile form, @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication, HttpServletRequest request, HttpServletResponse response) {
        Role role = request.getServletPath().endsWith("/rider") ? Role.RIDER : Role.DRIVER;
        onboarding.onboard(user.userId(), role, form.name().strip(), form.phone().strip());
        sessions.logout(request, response, authentication);
        new SecurityContextLogoutHandler().logout(request, response, authentication);
        return ResponseEntity.noContent().build();
    }

    record SessionUser(Long userId, String email, Role role, boolean onboardingCompleted) {}
    record CsrfMetadata(String headerName, String parameterName, String token) {}
    record Profile(@NotBlank @Size(max = 120) String name, @NotBlank @Size(max = 40) String phone) {}
}
