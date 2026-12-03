package pt.ua.tqs.mober.fleet;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface BicycleRepository extends JpaRepository<Bicycle, Long> {

	Optional<Bicycle> findByFleetId(String fleetId);

	/**
	 * Bloqueia a bicicleta até ao fim da transação. Quem muda o estado tem de passar por aqui: assim dois pedidos
	 * não validam a transição contra o mesmo estado antigo (o segundo espera e vê o estado já alterado).
	 * Ordem de bloqueio: primeiro a bicicleta, depois o hub ({@link HubRepository#findByIdentifierForUpdate}).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from Bicycle b where b.fleetId = :fleetId")
	Optional<Bicycle> findByFleetIdForUpdate(@Param("fleetId") String fleetId);

	boolean existsByFleetId(String fleetId);

	/** Lugares ocupados: só contam as bicicletas cujo hub atual é este. */
	long countByCurrentHub(Hub hub);

	List<Bicycle> findByStatus(BicycleStatus status);

	List<Bicycle> findByCurrentHubIdentifier(String identifier);

	List<Bicycle> findByStatusAndCurrentHubIdentifier(BicycleStatus status, String identifier);
}
