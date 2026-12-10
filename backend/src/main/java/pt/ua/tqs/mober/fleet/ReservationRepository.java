package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ReservationRepository extends JpaRepository<Reservation, Long> {
    Optional<Reservation> findByActiveUserId(Long userId);
    /** Só o identificador: o levantamento bloqueia a bicicleta antes de carregar a reserva. */
    @Query("select r.bicycle.fleetId from Reservation r where r.activeUserId = :userId")
    Optional<String> findActiveBicycleFleetId(@Param("userId") Long userId);
    @Query("select r.id from Reservation r where r.activeUserId is not null and r.expiresAt <= :now order by r.id")
    List<Long> findDueIds(@Param("now") Instant now);
}
