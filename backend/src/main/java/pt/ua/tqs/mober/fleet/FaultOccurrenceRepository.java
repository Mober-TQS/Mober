package pt.ua.tqs.mober.fleet;

import java.util.List;
import java.util.UUID;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

interface FaultOccurrenceRepository extends JpaRepository<FaultOccurrence, Long> {
	List<FaultOccurrence> findByBicycleIdAndPendingTrueOrderByObservedAtAscIdAsc(Long bicycleId);
	Optional<FaultOccurrence> findByBicycleIdAndFaultId(Long bicycleId, UUID faultId);
	List<FaultOccurrence> findByBicycleIdAndAwaitingPeriodIdIsNotNull(Long bicycleId);
}
