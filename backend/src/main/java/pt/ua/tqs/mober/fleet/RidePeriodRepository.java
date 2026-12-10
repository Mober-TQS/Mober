package pt.ua.tqs.mober.fleet;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface RidePeriodRepository extends JpaRepository<RidePeriod, Long> {
    Optional<RidePeriod> findByActiveRideId(Long rideId);
    Optional<RidePeriod> findByActiveBicycleId(Long bicycleId);
}
