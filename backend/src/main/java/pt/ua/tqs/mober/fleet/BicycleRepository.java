package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface BicycleRepository extends JpaRepository<Bicycle, Long> {

	/** Número de bicicletas num estado. Os estados sem bicicletas não aparecem no resultado da consulta. */
	interface StatusCount {
		BicycleStatus getStatus();

		long getTotal();
	}

	Optional<Bicycle> findByFleetId(String fleetId);

	/**
	 * Bloqueia a bicicleta até ao fim da transação. Quem muda o estado tem de passar por aqui: assim dois pedidos
	 * não validam a transição contra o mesmo estado antigo (o segundo espera e vê o estado já alterado).
	 * Ordem de bloqueio: primeiro a bicicleta, depois o hub ({@link HubRepository#findByIdentifierForUpdate}).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select b from Bicycle b where b.fleetId = :fleetId")
	Optional<Bicycle> findByFleetIdForUpdate(@Param("fleetId") String fleetId);

	/** Só o código, sem bloquear nem carregar a bicicleta: é consultado em cada leitura de telemetria. */
	@Query("select b.reportedFault from Bicycle b where b.fleetId = :fleetId")
	Optional<String> findReportedFault(@Param("fleetId") String fleetId);

	boolean existsByFleetId(String fleetId);

	/** Lugares ocupados: só contam as bicicletas cujo hub atual é este. */
	long countByCurrentHub(Hub hub);

	List<Bicycle> findByStatus(BicycleStatus status);

	List<Bicycle> findByCurrentHubIdentifier(String identifier);

	List<Bicycle> findByStatusAndCurrentHubIdentifier(BicycleStatus status, String identifier);

	/** Contagem global por estado (painel do administrador), numa só consulta em vez de uma por estado. */
	@Query("select b.status as status, count(b) as total from Bicycle b group by b.status")
	List<StatusCount> countGroupedByStatus();

	/**
	 * Bicicletas da frota ativa sem sinal (BR-DASH-03): nunca enviaram leituras ou a última é anterior a {@code cutoff}.
	 * Uma leitura feita exatamente em {@code cutoff} ainda conta como com sinal.
	 */
	@Query("select count(b) from Bicycle b where b.status <> pt.ua.tqs.mober.fleet.BicycleStatus.RETIRADA "
			+ "and (b.batteryUpdatedAt is null or b.batteryUpdatedAt < :cutoff)")
	long countActiveWithoutReadingSince(@Param("cutoff") Instant cutoff);

	/** Hora da leitura mais recente de qualquer bicicleta; {@code null} se nenhuma enviou leituras. */
	@Query("select max(b.batteryUpdatedAt) from Bicycle b")
	Instant findLatestReadingAt();
}
