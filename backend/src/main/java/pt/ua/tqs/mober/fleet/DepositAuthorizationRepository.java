package pt.ua.tqs.mober.fleet;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import jakarta.persistence.LockModeType;

interface DepositAuthorizationRepository extends JpaRepository<DepositAuthorization, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<DepositAuthorization> findByOperationKey(String operationKey);
}
