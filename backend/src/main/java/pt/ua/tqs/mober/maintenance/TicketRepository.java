package pt.ua.tqs.mober.maintenance;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import pt.ua.tqs.mober.fleet.Bicycle;

public interface TicketRepository extends JpaRepository<Ticket, Long> {

	/** Número de tickets num estado. Os estados sem tickets não aparecem no resultado da consulta. */
	interface StatusCount {
		TicketStatus getStatus();

		long getTotal();
	}

	/** Contagem global por estado (painel do administrador), numa só consulta. */
	@Query("select t.status as status, count(t) as total from Ticket t group by t.status")
	List<StatusCount> countGroupedByStatus();

	/** Traz logo a bicicleta, o hub, o responsável e o reporte, para a listagem não fazer uma consulta por ticket. */
	@Query("select t from Ticket t join fetch t.bicycle b left join fetch b.currentHub left join fetch t.assignee "
			+ "left join fetch t.faultReport r left join fetch r.reporter")
	List<Ticket> findAllWithDetails();

	/** Bloqueia o ticket até ao fim da transação: atribuições simultâneas são tratadas uma a uma. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from Ticket t where t.id = :id")
	Optional<Ticket> findByIdForUpdate(@Param("id") Long id);

	boolean existsByBicycleAndTypeAndStatusNot(Bicycle bicycle, TicketType type, TicketStatus status);

	/** Só o identificador do mais antigo: para o alterar é preciso carregá-lo com {@link #findByIdForUpdate}. */
	@Query("select min(t.id) from Ticket t where t.bicycle = :bicycle and t.type = :type "
			+ "and t.status <> pt.ua.tqs.mober.maintenance.TicketStatus.CONCLUIDO")
	Optional<Long> findUnfinishedId(@Param("bicycle") Bicycle bicycle, @Param("type") TicketType type);

	/**
	 * Só a bicicleta do ticket, sem o carregar: no fecho, a bicicleta é bloqueada antes do ticket, e um ticket lido
	 * antes do bloqueio podia ficar desatualizado.
	 */
	@Query("select t.bicycle.fleetId from Ticket t where t.id = :id")
	Optional<String> findBicycleFleetId(@Param("id") Long id);

	/** Outro ticket por concluir que impede a bicicleta (BR-MAN-15). */
	boolean existsByBicycleAndIdNotAndTypeInAndStatusNot(Bicycle bicycle, Long id, Collection<TicketType> types,
			TicketStatus status);
}
