package pt.ua.tqs.mober.fleet;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface RideRepository extends JpaRepository<Ride, Long> {

	/** A viagem aberta do estafeta, se tiver alguma. */
	Optional<Ride> findByActiveUserId(Long userId);

	/** Só o identificador: o reporte de avaria bloqueia a bicicleta antes de a carregar. */
	@Query("select r.bicycle.fleetId from Ride r where r.activeUserId = :userId")
	Optional<String> findActiveBicycleFleetId(@Param("userId") Long userId);
}
