package pt.ua.tqs.mober.fleet;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface UsagePeriodRepository extends JpaRepository<UsagePeriod, Long> {

	Optional<UsagePeriod> findByActiveUsageId(Long usageId);
	Optional<UsagePeriod> findByActiveBicycleId(Long bicycleId);
	List<UsagePeriod> findByUsageId(Long usageId);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from UsagePeriod p where p.activeBicycleId = :bicycleId")
	Optional<UsagePeriod> findByActiveBicycleIdForUpdate(@Param("bicycleId") Long bicycleId);

	/** O período aberto do estafeta: a bicicleta que tem consigo, se tiver alguma. */
	@Query("select p from UsagePeriod p where p.usage.activeUserId = :userId and p.activeUsageId is not null")
	Optional<UsagePeriod> findOpenByCourier(@Param("userId") Long userId);

	/** Só o identificador: o estafeta é bloqueado antes da bicicleta que tem consigo. */
	@Query("select p.usage.activeUserId from UsagePeriod p "
			+ "where p.bicycle.fleetId = :fleetId and p.activeBicycleId is not null")
	Optional<Long> findOpenCourierId(@Param("fleetId") String fleetId);

	/** Só o identificador: o reporte de avaria bloqueia a bicicleta antes de a carregar. */
	@Query("select p.bicycle.fleetId from UsagePeriod p "
			+ "where p.usage.activeUserId = :userId and p.activeUsageId is not null")
	Optional<String> findOpenBicycleFleetId(@Param("userId") Long userId);

	@Query("SELECT p FROM UsagePeriod p JOIN FETCH p.bicycle JOIN FETCH p.pickupHub LEFT JOIN FETCH p.returnHub WHERE p.usage.id IN :usageIds ORDER BY p.startedAt ASC, p.id ASC")
	List<UsagePeriod> findWithDetailsByUsageIdsOrderByStartedAtAscIdAsc(@Param("usageIds") List<Long> usageIds);
}
