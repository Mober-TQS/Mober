package pt.ua.tqs.mober.fleet;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface BicycleRepository extends JpaRepository<Bicycle, Long> {

	Optional<Bicycle> findByFleetId(String fleetId);

	boolean existsByFleetId(String fleetId);

	/** Lugares ocupados: só contam as bicicletas cujo hub atual é este. */
	long countByCurrentHub(Hub hub);

	List<Bicycle> findByStatus(BicycleStatus status);

	List<Bicycle> findByCurrentHubIdentifier(String identifier);

	List<Bicycle> findByStatusAndCurrentHubIdentifier(BicycleStatus status, String identifier);
}
