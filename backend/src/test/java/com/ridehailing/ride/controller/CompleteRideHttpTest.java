package com.ridehailing.ride.controller;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

import com.ridehailing.auth.config.SecurityConfig;
import com.ridehailing.auth.security.*;
import com.ridehailing.driver.model.Driver;
import com.ridehailing.driver.repository.DriverRepository;
import com.ridehailing.ride.model.Ride;
import com.ridehailing.ride.model.RideStatus;
import com.ridehailing.ride.repository.RideRepository;
import com.ridehailing.ride.service.RideServiceImpl;
import com.ridehailing.rider.repository.RiderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = RideController.class, properties = {
        "BFF_SECRET=test-client", "PROVISIONING_SECRET=test-service"})
@Import({SecurityConfig.class,
        RestAccessDeniedHandler.class, RestAuthenticationEntryPoint.class, RideServiceImpl.class})
class CompleteRideHttpTest {
    private MockMvc mvc;

    @BeforeEach
    void setUp(WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
    @MockitoBean com.ridehailing.auth.service.IdentityService identities;
    @MockitoBean RedisOidcSessions oidc;
    @org.springframework.boot.test.context.TestConfiguration
    static class TestValidation {
        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        RedisAuthorizedClients browserClients() {
            return mock(RedisAuthorizedClients.class);
        }

        @org.springframework.context.annotation.Bean
        SessionValidation validation() {
            var validation = mock(SessionValidation.class);
        when(validation.filter()).thenReturn(new org.springframework.web.filter.OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(jakarta.servlet.http.HttpServletRequest req,
                    jakarta.servlet.http.HttpServletResponse res, jakarta.servlet.FilterChain chain)
                    throws java.io.IOException, jakarta.servlet.ServletException {
                chain.doFilter(req, res);
            }
        });
            return validation;
        }
    }
    @MockitoBean DriverRepository drivers;
    @MockitoBean RideRepository rides;
    @MockitoBean RiderRepository riders;


    private MockHttpServletRequestBuilder requestAs(String role) {
        return patch("/rides/9/complete").with(asUser(role)).with(csrf());
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor asUser(String role) {
        var token = org.springframework.security.oauth2.core.oidc.OidcIdToken.withTokenValue("test")
                .subject("test-subject").build();
        var user = new AuthenticatedUser(42L,
                java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role)), token);
        return authentication(new org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken(
                user, user.getAuthorities(), "keycloak"));
    }

    private void driverProfile() {
        Driver driver = new Driver();
        driver.setId(7L);
        when(drivers.findByUserId(42L)).thenReturn(Optional.of(driver));
    }

    private Ride assignedTo(long driverId) {
        Ride ride = new Ride();
        ride.setId(9L);
        ride.setDriverId(driverId);
        ride.setStatus(RideStatus.ACTIVE);
        lenient().when(rides.findById(9L)).thenReturn(Optional.of(ride));
        lenient().when(rides.lockById(9L)).thenReturn(Optional.of(ride));
        return ride;
    }

    @Test
    void assignedDriverCompletesRide() throws Exception {
        driverProfile();
        Ride ride = assignedTo(7L);
        when(rides.save(ride)).thenReturn(ride);
        mvc.perform(requestAs("DRIVER")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        verify(rides).save(ride);
    }

    @Test
    void anotherDriverIsForbidden() throws Exception {
        driverProfile();
        Ride ride = assignedTo(42L);
        mvc.perform(requestAs("DRIVER")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Access denied"));
        assertThat(ride.getStatus()).isEqualTo(RideStatus.ACTIVE);
        verify(rides, never()).save(any());
    }

    @Test
    void riderIsForbiddenBeforeLookup() throws Exception {
        mvc.perform(requestAs("RIDER")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.detail").value("Access denied"));
        verifyNoInteractions(drivers, rides);
    }

    @Test
    void missingRideIsNotFound() throws Exception {
        driverProfile();
        mvc.perform(requestAs("DRIVER")).andExpect(status().isNotFound());
        verify(rides).lockById(9L);
        verify(rides, never()).save(any());
    }

    @Test
    void missingDriverProfileIsForbidden() throws Exception {
        mvc.perform(requestAs("DRIVER")).andExpect(status().isForbidden());
        verifyNoInteractions(rides);
    }

    @Test
    void missingAuthenticationIsUnauthorized() throws Exception {
        mvc.perform(patch("/rides/9/complete").with(csrf())).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Authentication required"));
        verifyNoInteractions(drivers, rides);
    }

    @Test
    void invalidAuthenticationIsUnauthorized() throws Exception {
        mvc.perform(patch("/rides/9/complete").header("Authorization", "Bearer invalid").with(csrf()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Authentication required"));
        verifyNoInteractions(drivers, rides);
    }

    @Test
    void authenticatedMutationRequiresCsrf() throws Exception {
        mvc.perform(patch("/rides/9/complete").with(asUser("DRIVER"))).andExpect(status().isForbidden());
        verifyNoInteractions(drivers, rides);
    }

    @Test
    void cancelledRideCannotBeCompleted() throws Exception {
        driverProfile();
        assignedTo(7L).setStatus(RideStatus.CANCELLED);
        mvc.perform(requestAs("DRIVER")).andExpect(status().isConflict());
        verify(rides, never()).save(any());
    }

    @Test
    void driverCanReadTheirRideThroughTheSecurityChain() throws Exception {
        driverProfile();
        assignedTo(7L);
        mvc.perform(get("/rides/9").with(asUser("DRIVER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.driverId").value(7));
    }

    @Test
    void driverHistoryRequiresAuthenticationAndDriverRole() throws Exception {
        mvc.perform(get("/rides/driver/7")).andExpect(status().isUnauthorized());
        mvc.perform(get("/rides/driver/7").with(asUser("RIDER")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(drivers, riders, rides);
    }
}
