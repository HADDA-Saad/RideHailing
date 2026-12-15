package com.ridehailing.auth.service;

import com.ridehailing.auth.model.Role;
import com.ridehailing.auth.repository.UserRepository;
import com.ridehailing.driver.service.DriverService;
import com.ridehailing.rider.service.RiderService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class OnboardingService {
    private final UserRepository users;
    private final RiderService riders;
    private final DriverService drivers;
    private final ProvisioningClient provisioning;
    private final TransactionTemplate transaction;

    public OnboardingService(UserRepository users, RiderService riders, DriverService drivers,
                             ProvisioningClient provisioning, TransactionTemplate transaction) {
        this.users = users;
        this.riders = riders;
        this.drivers = drivers;
        this.provisioning = provisioning;
        this.transaction = transaction;
    }

    public void onboard(long id, Role role, String name, String phone) {
        String subject = transaction.execute(status -> {
            var user = users.lockById(id).orElseThrow();
            if (user.getRole() != null && user.getRole() != role) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Profile type cannot be changed");
            }
            if (user.isOnboardingComplete()) {
                return null;
            }
            if (user.getRole() == null) {
                if (role == Role.RIDER) {
                    riders.register(id, name, user.getEmail(), phone);
                } else {
                    drivers.register(id, name, user.getEmail(), phone);
                }
                user.setRole(role);
            }
            return user.getExternalSubject();
        });
        if (subject != null) {
            provisioning.assign(subject, role);
            transaction.executeWithoutResult(status -> users.lockById(id).orElseThrow().setOnboardingComplete(true));
        }
    }
}
