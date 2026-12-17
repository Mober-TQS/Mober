package pt.ua.tqs.mober.fleet;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PaymentRepository extends JpaRepository<Payment, Long> {

    Optional<Payment> findByIdempotencyKey(String idempotencyKey);

    List<Payment> findByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    List<Payment> findByUsageIdOrderByCreatedAtDescIdDesc(Long usageId);

    List<Payment> findByUsageIdInOrderByCreatedAtDescIdDesc(List<Long> usageIds);

    /** Cobranças falhadas de utilizações que ainda não têm nenhuma cobrança bem-sucedida, da mais recente para a mais antiga. */
    @Query("""
            select p from Payment p
            where p.user.id = :userId and p.type = :type and p.status = :failed and p.usage is not null
              and not exists (select s.id from Payment s
                              where s.usage = p.usage and s.type = :type and s.status = :succeeded)
            order by p.createdAt desc, p.id desc
            """)
    List<Payment> findUnpaidCharges(@Param("userId") Long userId, @Param("type") Payment.Type type,
                                    @Param("failed") Payment.Status failed, @Param("succeeded") Payment.Status succeeded);
}
