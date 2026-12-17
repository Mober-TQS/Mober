package pt.ua.tqs.mober.fleet;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

interface DepositAuthorizationRepository extends JpaRepository<DepositAuthorization, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<DepositAuthorization> findByOperationKey(String operationKey);

    @Query("select d from DepositAuthorization d where d.operationKey = :operationKey")
    Optional<DepositAuthorization> findReadOnlyByOperationKey(@Param("operationKey") String operationKey);

    List<DepositAuthorization> findByOperationKeyIn(Collection<String> operationKeys);

    List<DepositAuthorization> findByUserIdOrderByAuthorizedAtDesc(Long userId);
}
