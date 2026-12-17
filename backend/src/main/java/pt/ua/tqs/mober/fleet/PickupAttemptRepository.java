package pt.ua.tqs.mober.fleet;

import java.util.Optional;
import java.util.List;
import java.time.Instant;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;

interface PickupAttemptRepository extends JpaRepository<PickupAttempt, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PickupAttempt> findByRequestKey(String requestKey);
    interface RecoveryCandidate {
        String getRequestKey();
        Long getUserId();
    }

    @Query("""
            select p.requestKey as requestKey, p.user.id as userId from PickupAttempt p
            where (p.nextRecoveryAt is null or p.nextRecoveryAt <= :now)
              and ((p.status in (pt.ua.tqs.mober.fleet.PickupAttempt.Status.DESBLOQUEIO_PENDENTE,
                                  pt.ua.tqs.mober.fleet.PickupAttempt.Status.RECONCILIACAO_PENDENTE)
                    and p.commandLeaseUntil is not null and p.commandLeaseUntil <= :now)
                   or p.status in (pt.ua.tqs.mober.fleet.PickupAttempt.Status.DESBLOQUEIO_CONFIRMADO,
                                   pt.ua.tqs.mober.fleet.PickupAttempt.Status.RECUSA_CONFIRMADA)
                   or (p.status = pt.ua.tqs.mober.fleet.PickupAttempt.Status.PREPARADA
                       and p.createdAt <= :preparationCutoff))
            order by p.createdAt, p.id
            """)
    List<RecoveryCandidate> findRecoveryCandidates(Instant now, Instant preparationCutoff, Pageable page);

    @Query("select p.user.id from PickupAttempt p where p.requestKey = :key")
    Optional<Long> findUserIdByKey(String key);

    @Query("""
            select p from PickupAttempt p join fetch p.bicycle b left join fetch b.currentHub
            where p.status = pt.ua.tqs.mober.fleet.PickupAttempt.Status.REVISAO_MANUAL
            order by p.createdAt, p.id
            """)
    List<PickupAttempt> findAwaitingManualReview();

    Optional<PickupAttempt> findByPendingUserId(Long userId);
    Optional<PickupAttempt> findByPendingBicycleId(Long bicycleId);
    @Query("select p.bicycle.fleetId from PickupAttempt p where p.requestKey = :key and p.user.id = :userId")
    Optional<String> findOwnedBicycle(String key, Long userId);
}
