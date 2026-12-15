package com.ridehailing.ride.service;

import com.ridehailing.auth.model.Role;

import com.ridehailing.ride.model.Ride;
import com.ridehailing.driver.model.Driver;
import com.ridehailing.driver.repository.DriverRepository;
import com.ridehailing.ride.model.RideStatus;
import com.ridehailing.ride.repository.RideRepository;
import com.ridehailing.rider.model.Rider;
import com.ridehailing.rider.repository.RiderRepository;
import org.springframework.security.access.AccessDeniedException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
class RideServiceImplTest {
    @Mock
    RideRepository rideRepo;
    @Mock
    DriverRepository driverRepo;
    @Mock
    RiderRepository riderRepo;

    @InjectMocks
    RideServiceImpl service;

    private void rideRepoEchoesSaved(){
        when(rideRepo.save(any(Ride.class))).thenAnswer(inv->inv.getArgument(0));
    }

    private Ride rideWithStatus(RideStatus status) {
        Ride ride = new Ride();
        ride.setDriverId(1L);
        ride.setRiderId(2L);
        ride.setStatus(status);
        return ride;
    }


    @Test
    void requestRide_savesActiveRideForResolvedRider() {
        Rider rider = new Rider();
        rider.setId(7L);
        when(riderRepo.findByUserId(42L)).thenReturn(Optional.of(rider));
        rideRepoEchoesSaved();

        when(driverRepo.existsById(10L)).thenReturn(true);
        Ride result = service.requestRide(10L, 42L);

        verify(rideRepo).save(result);
        assertThat(result.getRiderId()).isEqualTo(7L);
        assertThat(result.getDriverId()).isEqualTo(10L);
        assertThat(result.getStatus()).isEqualTo(RideStatus.ACTIVE);
    }

    @Test
    void requestRide_deniesMissingRiderProfileBeforeSave() {
        when(riderRepo.findByUserId(42L)).thenReturn(Optional.empty());

        assertThrows(AccessDeniedException.class, () -> service.requestRide(10L, 42L));
        verify(rideRepo, never()).save(any());
    }


    @Test
    void participantReadUsesTheProfileForTheAuthenticatedRole() {
        Ride ride = rideWithStatus(RideStatus.COMPLETED);
        Rider rider = new Rider();
        rider.setId(ride.getRiderId());
        when(riderRepo.findByUserId(42L)).thenReturn(Optional.of(rider));
        when(rideRepo.findById(9L)).thenReturn(Optional.of(ride));
        assertThat(service.findById(9L, 42L, Role.RIDER)).isSameAs(ride);
        Driver driver = new Driver();
        driver.setId(rider.getId());
        when(driverRepo.findByUserId(43L)).thenReturn(Optional.of(driver));
        assertThrows(AccessDeniedException.class, () -> service.findById(9L, 43L, Role.DRIVER));
    }

    @Test
    void findByDriverId_delegatesToRepository() {
        List<Ride> rides = List.of(rideWithStatus(RideStatus.ACTIVE));
        when(rideRepo.findByDriverId(10L)).thenReturn(rides);
        Driver driver = new Driver();
        driver.setId(10L);
        when(driverRepo.findByUserId(42L)).thenReturn(Optional.of(driver));
        assertThrows(AccessDeniedException.class, () -> service.findByDriverId(42L, 42L));
        assertThat(service.findByDriverId(10L, 42L)).isSameAs(rides);
    }

    @Test
    void riderHistoryIsOwnerOnly() {
        Rider rider = new Rider();
        rider.setId(7L);
        when(riderRepo.findByUserId(42L)).thenReturn(Optional.of(rider));
        assertThrows(AccessDeniedException.class, () -> service.findByRiderId(42L, 42L));
        verify(rideRepo, never()).findByRiderId(42L);
        service.findByRiderId(7L, 42L);
        verify(rideRepo).findByRiderId(7L);
    }

    @ParameterizedTest
    @EnumSource(RideStatus.class)
    void onlyActiveRidesCanBeCompleted(RideStatus status) {
        Ride ride = rideWithStatus(status);
        when(rideRepo.lockById(1L)).thenReturn(Optional.of(ride));
        Driver driver = new Driver();
        driver.setId(ride.getDriverId());
        when(driverRepo.findByUserId(42L)).thenReturn(Optional.of(driver));
        if (status == RideStatus.ACTIVE) {
            rideRepoEchoesSaved();
            assertThat(service.completeRide(1L, 42L).getStatus()).isEqualTo(RideStatus.COMPLETED);
        } else {
            assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> service.completeRide(1L, 42L));
            assertThat(ride.getStatus()).isEqualTo(status);
            verify(rideRepo, never()).save(any());
        }
    }

    @Test
    void statusQueriesAreScopedToCallerProfile() {
        Rider rider = new Rider();
        rider.setId(7L);
        Driver driver = new Driver();
        driver.setId(8L);
        when(riderRepo.findByUserId(42L)).thenReturn(Optional.of(rider));
        when(driverRepo.findByUserId(43L)).thenReturn(Optional.of(driver));
        service.findByStatus(RideStatus.ACTIVE, 42L, Role.RIDER);
        service.findByStatus(RideStatus.ACTIVE, 43L, Role.DRIVER);
        verify(rideRepo).findByStatusAndRiderId(RideStatus.ACTIVE, 7L);
        verify(rideRepo).findByStatusAndDriverId(RideStatus.ACTIVE, 8L);
    }
}
