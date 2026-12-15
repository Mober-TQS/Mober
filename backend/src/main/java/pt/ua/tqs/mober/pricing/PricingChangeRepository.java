package pt.ua.tqs.mober.pricing;

import java.util.Optional;

import org.springframework.data.repository.Repository;

/** Só expõe inserção e leitura: o histórico não se altera nem se apaga (BR-ADM04-05). */
interface PricingChangeRepository extends Repository<PricingChange, Long> {

	PricingChange save(PricingChange change);

	/** A alteração em vigor é a de maior id, mesmo que várias tenham a mesma hora. */
	Optional<PricingChange> findFirstByOrderByIdDesc();
}
