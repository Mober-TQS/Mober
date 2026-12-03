package pt.ua.tqs.mober.fleet;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface HubRepository extends JpaRepository<Hub, Long> {

	Optional<Hub> findByIdentifier(String identifier);

	boolean existsByIdentifier(String identifier);

	boolean existsByNameKey(String nameKey);

	/**
	 * Bloqueia o hub até ao fim da transação. Quem conta a ocupação e depois coloca uma bicicleta
	 * tem de passar por aqui, para que dois pedidos não ocupem a mesma última vaga.
	 * Quando a bicicleta também é bloqueada, é bloqueada antes do hub, para evitar bloqueios mútuos.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select h from Hub h where h.identifier = :identifier")
	Optional<Hub> findByIdentifierForUpdate(@Param("identifier") String identifier);
}
