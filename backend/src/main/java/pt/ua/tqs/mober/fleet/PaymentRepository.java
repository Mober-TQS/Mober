package pt.ua.tqs.mober.fleet;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    List<Payment> findByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    List<Payment> findByUsageIdOrderByCreatedAtDescIdDesc(Long usageId);

    Optional<Payment> findFirstByUserIdAndTypeAndStatusOrderByCreatedAtDescIdDesc(
            Long userId, Payment.Type type, Payment.Status status);

    boolean existsByUsageIdAndTypeAndStatus(Long usageId, Payment.Type type, Payment.Status status);
}
