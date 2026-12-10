package pt.ua.tqs.mober.fleet;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface UsagePeriodRepository extends JpaRepository<UsagePeriod, Long> {

	Optional<UsagePeriod> findByActiveUsageId(Long usageId);
	Optional<UsagePeriod> findByActiveBicycleId(Long bicycleId);

	/** O período aberto do estafeta: a bicicleta que tem consigo, se tiver alguma. */
	@Query("select p from UsagePeriod p where p.usage.activeUserId = :userId and p.activeUsageId is not null")
	Optional<UsagePeriod> findOpenByCourier(@Param("userId") Long userId);

	/** Só o identificador: o reporte de avaria bloqueia a bicicleta antes de a carregar. */
	@Query("select p.bicycle.fleetId from UsagePeriod p "
			+ "where p.usage.activeUserId = :userId and p.activeUsageId is not null")
	Optional<String> findOpenBicycleFleetId(@Param("userId") Long userId);
}
