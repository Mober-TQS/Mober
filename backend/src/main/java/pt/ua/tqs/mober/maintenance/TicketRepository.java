package pt.ua.tqs.mober.maintenance;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import pt.ua.tqs.mober.fleet.Bicycle;

public interface TicketRepository extends JpaRepository<Ticket, Long> {

	/** Traz logo a bicicleta, o hub, o responsável e o reporte, para a listagem não fazer uma consulta por ticket. */
	@Query("select t from Ticket t join fetch t.bicycle b left join fetch b.currentHub left join fetch t.assignee "
			+ "left join fetch t.faultReport r left join fetch r.reporter")
	List<Ticket> findAllWithDetails();

	/** Bloqueia o ticket até ao fim da transação: atribuições simultâneas são tratadas uma a uma. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from Ticket t where t.id = :id")
	Optional<Ticket> findByIdForUpdate(@Param("id") Long id);

	boolean existsByBicycleAndTypeAndStatusNot(Bicycle bicycle, TicketType type, TicketStatus status);
}
