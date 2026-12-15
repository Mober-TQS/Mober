package pt.ua.tqs.mober.fleet;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

interface UsageRepository extends JpaRepository<Usage, Long> {

	/** A utilização ativa do estafeta, se tiver alguma. */
	Optional<Usage> findByActiveUserId(Long userId);

	Optional<Usage> findByReturnIdempotencyKey(String returnIdempotencyKey);
}
