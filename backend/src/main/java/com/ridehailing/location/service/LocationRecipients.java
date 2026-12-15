package com.ridehailing.location.service;

import com.ridehailing.driver.service.DriverService;
import com.ridehailing.ride.service.RideService;
import java.util.LinkedHashSet;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class LocationRecipients {
    private final RideService rides;
    private final DriverService drivers;

    public LocationRecipients(RideService rides, DriverService drivers) {
        this.rides = rides;
        this.drivers = drivers;
    }

    public Set<Long> forDriver(Long driverId) {
        Set<Long> recipients = new LinkedHashSet<>(rides.activeRiderUserIds(driverId));
        recipients.add(drivers.findById(driverId).getUserId());
        return recipients;
    }
}
