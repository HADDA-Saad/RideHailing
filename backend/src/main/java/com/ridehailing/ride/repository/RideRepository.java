package com.ridehailing.ride.repository;

    import com.ridehailing.ride.model.Ride;
    import com.ridehailing.ride.model.RideStatus;
    import org.springframework.data.jpa.repository.JpaRepository;

    import java.util.List;
    import java.util.Optional;

    public interface RideRepository extends JpaRepository<Ride,Long> {
        @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
        @org.springframework.data.jpa.repository.Query("select r from Ride r where r.id = :id")
        Optional<Ride> lockById(Long id);
        List<Ride> findByRiderId(Long id);
        List<Ride> findByDriverId(Long id);
        List<Ride> findByStatusAndDriverId(RideStatus status, Long driverId);
        List<Ride> findByStatusAndRiderId(RideStatus status, Long riderId);
        boolean existsByDriverIdAndRiderIdAndStatus(Long driverId, Long riderId, RideStatus status);
    }
