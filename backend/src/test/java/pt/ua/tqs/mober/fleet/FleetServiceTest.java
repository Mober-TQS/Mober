package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import pt.ua.tqs.mober.fleet.FleetService.BicycleView;
import pt.ua.tqs.mober.fleet.FleetService.HubView;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Regras BR-INV-01 a BR-INV-07 e BR-INV-10, sem base de dados: os repositórios são mocks. */
@ExtendWith(MockitoExtension.class)
class FleetServiceTest {

	private static final BigDecimal LAT = new BigDecimal("40.6412");
	private static final BigDecimal LON = new BigDecimal("-8.6501");
	private static final String FLEET_ID = "mober-bike-0001";
	private static final Instant NOW = Instant.parse("2026-12-06T10:15:30Z");
	private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

	@Mock
	HubRepository hubs;

	@Mock
	BicycleRepository bicycles;

	FleetService service;

	/**
	 * Hub de capacidade 3 onde estão as bicicletas dos testes de registo e de estado. É só um objeto em memória:
	 * nada é gravado, e os testes de criação de hubs não o usam.
	 */
	Hub hub;

	@BeforeEach
	void setUp() {
		service = new FleetService(hubs, bicycles, new FleetProperties(new BigDecimal("75")), CLOCK, event -> {});
		hub = new Hub("hub-forum", "Forum Aveiro", LAT, LON, 3);
	}

	// ---- hubs (BR-INV-01) ----

	@Test
	void createsAnActiveHubWithAllItsSlotsFree() {
		when(hubs.existsByIdentifier("hub-estacao")).thenReturn(false);
		when(hubs.existsByNameKey("estação de aveiro")).thenReturn(false);
		ArgumentCaptor<Hub> saved = ArgumentCaptor.forClass(Hub.class);

		HubView created = service.createHub("hub-estacao", "  Estação de Aveiro ", LAT, LON, 3);

		verify(hubs).saveAndFlush(saved.capture());
		assertThat(saved.getValue().getName()).isEqualTo("Estação de Aveiro");
		assertThat(saved.getValue().isActive()).isTrue();
		assertThat(created.identifier()).isEqualTo("hub-estacao");
		assertThat(created.name()).isEqualTo("Estação de Aveiro");
		assertThat(created.active()).isTrue();
		assertThat(created.occupied()).isZero();
		assertThat(created.freeSlots()).isEqualTo(3);
	}

	@Test
	void rejectsADuplicateHubIdentifier() {
		when(hubs.existsByIdentifier("hub-forum")).thenReturn(true);

		assertFails(() -> service.createHub("hub-forum", "Outro", LAT, LON, 3), FleetException.Duplicate.class);
		verify(hubs, never()).saveAndFlush(any());
	}

	@Test
	void rejectsADuplicateHubNameIgnoringCase() {
		when(hubs.existsByNameKey("forum aveiro")).thenReturn(true);

		assertFails(() -> service.createHub("hub-novo", "FORUM AVEIRO", LAT, LON, 3), FleetException.Duplicate.class);
		verify(hubs, never()).saveAndFlush(any());
	}

	/** Dois pedidos que passam as verificações ao mesmo tempo: a restrição unique da base decide. */
	@Test
	void aUniqueConstraintViolationIsReportedAsADuplicate() {
		when(hubs.saveAndFlush(any(Hub.class))).thenThrow(new DataIntegrityViolationException("name_key"));

		assertFails(() -> service.createHub("hub-novo", "Forum Aveiro", LAT, LON, 3), FleetException.Duplicate.class);
	}

	@Test
	void reportsOccupancyAndFreeSlotsOfAHub() {
		when(hubs.findByIdentifier("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(2L);

		HubView view = service.getHub("hub-forum");

		assertThat(view.occupied()).isEqualTo(2);
		assertThat(view.freeSlots()).isEqualTo(1);
	}

	/**
	 * Só conta as bicicletas que se podem reservar; os limites da elegibilidade (74 %, 75 %, avaria, hub inativo)
	 * estão em {@code BicycleTest}.
	 */
	@Test
	void aHubCountsOnlyItsEligibleBicycles() {
		Bicycle charged = new Bicycle("mober-bike-0001", hub);
		charged.setBatteryPercent(new BigDecimal("80"));
		Bicycle lowBattery = new Bicycle("mober-bike-0002", hub);
		lowBattery.setBatteryPercent(new BigDecimal("40"));
		Bicycle unknownBattery = new Bicycle("mober-bike-0003", hub);
		when(hubs.findByIdentifier("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(3L);
		when(bicycles.findByCurrentHubIdentifier("hub-forum")).thenReturn(List.of(charged, lowBattery, unknownBattery));

		HubView view = service.getHub("hub-forum");

		assertThat(view.occupied()).isEqualTo(3);
		assertThat(view.eligibleBicycles()).isEqualTo(1);
	}

	@Test
	void listsEveryHubWithItsOccupancy() {
		when(hubs.findAll()).thenReturn(List.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(1L);

		assertThat(service.listHubs()).singleElement()
				.satisfies(view -> assertThat(view.freeSlots()).isEqualTo(2));
	}

	@Test
	void unknownHubIsNotFound() {
		assertFails(() -> service.getHub("hub-x"), FleetException.NotFound.class);
	}

	// ---- registo de bicicletas (BR-INV-02 a BR-INV-04) ----

	@Test
	void registersABicycleInAHubWithAFreeSlot() {
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(2L); // capacidade 3: a última vaga

		BicycleView created = service.registerBicycle(FLEET_ID, "hub-forum");

		assertThat(created.status()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(created.hubIdentifier()).isEqualTo("hub-forum");
		assertThat(created.batteryPercent()).isNull();
		assertThat(created.eligibleForBooking()).isFalse();
		verify(bicycles).saveAndFlush(any(Bicycle.class));
	}

	@Test
	void rejectsABicycleWhenTheHubIsFull() {
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(3L);

		assertFails(() -> service.registerBicycle(FLEET_ID, "hub-forum"), FleetException.HubFull.class);
		verify(bicycles, never()).saveAndFlush(any());
	}

	@Test
	void rejectsABicycleForAnUnknownHub() {
		assertFails(() -> service.registerBicycle(FLEET_ID, "hub-x"), FleetException.NotFound.class);
	}

	@Test
	void rejectsABicycleForAnInactiveHub() {
		hub.deactivate();
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));

		assertFails(() -> service.registerBicycle(FLEET_ID, "hub-forum"), FleetException.HubInactive.class);
		verify(bicycles, never()).saveAndFlush(any());
	}

	@Test
	void rejectsADuplicateFleetId() {
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.existsByFleetId(FLEET_ID)).thenReturn(true);

		assertFails(() -> service.registerBicycle(FLEET_ID, "hub-forum"), FleetException.Duplicate.class);
		verify(bicycles, never()).saveAndFlush(any());
	}

	/** Dois registos do mesmo identificador ao mesmo tempo: a restrição unique da base decide. */
	@Test
	void aFleetIdConstraintViolationIsReportedAsADuplicate() {
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.saveAndFlush(any(Bicycle.class))).thenThrow(new DataIntegrityViolationException("fleet_id"));

		assertFails(() -> service.registerBicycle(FLEET_ID, "hub-forum"), FleetException.Duplicate.class);
	}

	// ---- estados que o administrador não pode pedir (BR-INV-10) ----

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "RESERVADA", "EM_USO", "SUSPEITA_AVARIA" })
	void rejectsStatesThatBelongToOtherFlows(BicycleStatus target) {
		assertFails(() -> service.changeStatus(FLEET_ID, target, null), FleetException.InvalidRequest.class);
	}

	@Test
	void unknownBicycleIsNotFound() {
		assertFails(() -> service.changeStatus(FLEET_ID, BicycleStatus.RETIRADA, null),
				FleetException.NotFound.class);
	}

	// ---- desativar (BR-INV-05) ----

	@Test
	void deactivatingAnAvailableBicycleFreesItsSlot() {
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);

		BicycleView view = service.changeStatus(FLEET_ID, BicycleStatus.MANUTENCAO, null);

		assertThat(view.status()).isEqualTo(BicycleStatus.MANUTENCAO);
		assertThat(view.hubIdentifier()).isNull();
		assertThat(bicycle.getCurrentHub()).isNull();
	}

	/** Transições que nem o diagrama de estados permite. */
	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "RESERVADA", "MANUTENCAO", "RETIRADA" })
	void deactivationIsRejectedWhenTheLifecycleForbidsIt(BicycleStatus current) {
		Bicycle bicycle = bicycleIn(current);

		assertFails(() -> service.changeStatus(FLEET_ID, BicycleStatus.MANUTENCAO, null),
				FleetException.InvalidTransition.class);
		assertThat(bicycle.getStatus()).isEqualTo(current);
	}

	/**
	 * {@code EM_USO -> MANUTENCAO} e {@code SUSPEITA_AVARIA -> MANUTENCAO} existem no diagrama, mas são a recolha
	 * confirmada pelo operador (Épico 7), que fecha o período de uso aberto e fica num ticket. Desativar pelo pedido
	 * administrativo deixaria esse período aberto, por isso é recusado.
	 */
	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "EM_USO", "SUSPEITA_AVARIA" })
	void maintenanceAfterATripOrAFaultIsTheOperatorCollection(BicycleStatus current) {
		Bicycle bicycle = bicycleIn(current);

		assertThatThrownBy(() -> service.changeStatus(FLEET_ID, BicycleStatus.MANUTENCAO, null))
				.isInstanceOf(FleetException.TransitionOfAnotherFlow.class)
				.hasMessageContaining("recolha confirmada pelo operador");
		assertThat(bicycle.getStatus()).isEqualTo(current);
	}

	// ---- ativar (BR-INV-06) ----

	@Test
	void activatingPlacesTheBicycleInAHubWithAFreeSlot() {
		Bicycle bicycle = bicycleIn(BicycleStatus.MANUTENCAO);
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(2L);

		BicycleView view = service.changeStatus(FLEET_ID, BicycleStatus.DISPONIVEL, "hub-forum");

		assertThat(view.status()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(view.hubIdentifier()).isEqualTo("hub-forum");
		assertThat(bicycle.getCurrentHub()).isSameAs(hub);
	}

	@ParameterizedTest(name = "hub de destino [{0}]")
	@NullAndEmptySource
	@ValueSource(strings = " ")
	void activatingRequiresADestinationHub(String destination) {
		bicycleIn(BicycleStatus.MANUTENCAO);

		assertFails(() -> service.changeStatus(FLEET_ID, BicycleStatus.DISPONIVEL, destination),
				FleetException.InvalidRequest.class);
	}

	@Test
	void activatingIntoAFullHubIsRejectedAndKeepsTheBicycleInMaintenance() {
		Bicycle bicycle = bicycleIn(BicycleStatus.MANUTENCAO);
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(3L);

		assertFails(() -> service.changeStatus(FLEET_ID, BicycleStatus.DISPONIVEL, "hub-forum"),
				FleetException.HubFull.class);
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.MANUTENCAO);
		assertThat(bicycle.getCurrentHub()).isNull();
	}

	@Test
	void activatingIntoAnUnknownHubIsNotFound() {
		bicycleIn(BicycleStatus.MANUTENCAO);

		assertFails(() -> service.changeStatus(FLEET_ID, BicycleStatus.DISPONIVEL, "hub-x"),
				FleetException.NotFound.class);
	}

	@Test
	void activatingIsRejectedWhileAFaultBlocksTheBicycle() {
		Bicycle bicycle = bicycleIn(BicycleStatus.MANUTENCAO);
		bicycle.setFaultBlocked(true);

		assertFails(() -> service.changeStatus(FLEET_ID, BicycleStatus.DISPONIVEL, "hub-forum"),
				FleetException.FaultBlocked.class);
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.MANUTENCAO);
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "DISPONIVEL", "SUSPEITA_AVARIA", "RETIRADA" })
	void activationIsRejectedWhenTheLifecycleForbidsIt(BicycleStatus current) {
		bicycleIn(current);

		assertFails(() -> service.changeStatus(FLEET_ID, BicycleStatus.DISPONIVEL, "hub-forum"),
				FleetException.InvalidTransition.class);
	}

	/** Voltar a DISPONIVEL a partir de uma reserva ou de uma viagem é o cancelamento ou a devolução. */
	@ParameterizedTest
	@CsvSource({ "RESERVADA, cancelamento ou a expiração da reserva", "EM_USO, devolução no hub" })
	void availabilityAfterABookingOrATripBelongsToThoseFlows(BicycleStatus current, String flow) {
		bicycleIn(current);

		assertThatThrownBy(() -> service.changeStatus(FLEET_ID, BicycleStatus.DISPONIVEL, "hub-forum"))
				.isInstanceOf(FleetException.TransitionOfAnotherFlow.class)
				.hasMessageContaining(flow);
	}

	// ---- retirar (BR-INV-07) ----

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "DISPONIVEL", "MANUTENCAO" })
	void retiringFreesTheSlotAndIsFinal(BicycleStatus current) {
		Bicycle bicycle = bicycleIn(current);

		BicycleView view = service.changeStatus(FLEET_ID, BicycleStatus.RETIRADA, null);

		assertThat(view.status()).isEqualTo(BicycleStatus.RETIRADA);
		assertThat(view.hubIdentifier()).isNull();
		assertThat(bicycle.getCurrentHub()).isNull();
		assertThat(view.eligibleForBooking()).isFalse();
		verify(bicycles, never()).delete(any());
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "RESERVADA", "EM_USO", "SUSPEITA_AVARIA", "RETIRADA" })
	void cannotRetireFromOtherStates(BicycleStatus current) {
		Bicycle bicycle = bicycleIn(current);

		assertFails(() -> service.changeStatus(FLEET_ID, BicycleStatus.RETIRADA, null),
				FleetException.InvalidTransition.class);
		assertThat(bicycle.getStatus()).isEqualTo(current);
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "DISPONIVEL", "MANUTENCAO" })
	void aRetiredBicycleNeverComesBack(BicycleStatus target) {
		bicycleIn(BicycleStatus.RETIRADA);

		assertFails(() -> service.changeStatus(FLEET_ID, target, "hub-forum"), FleetException.InvalidTransition.class);
	}

	// ---- mover entre hubs (BR-INV-11) ----

	private Hub destination() {
		return new Hub("hub-estacao", "Estação de Aveiro", LAT, LON, 2);
	}

	@Test
	void movingAnAvailableBicycleChangesItsHubAndKeepsItAvailable() {
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);
		Hub target = destination();
		when(hubs.findByIdentifierForUpdate("hub-estacao")).thenReturn(Optional.of(target));
		when(bicycles.countByCurrentHub(target)).thenReturn(1L); // capacidade 2: a última vaga

		BicycleView view = service.moveBicycle(FLEET_ID, "hub-forum", "hub-estacao");

		assertThat(view.hubIdentifier()).isEqualTo("hub-estacao");
		assertThat(view.status()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(bicycle.getCurrentHub()).isSameAs(target);
	}

	/** Não há nada a mover: recusa antes de bloquear ou ler o que quer que seja. */
	@Test
	void movingToTheSameHubIsAnInvalidRequestThatDoesNotTouchTheDatabase() {
		assertFails(() -> service.moveBicycle(FLEET_ID, "hub-forum", "hub-forum"), FleetException.InvalidRequest.class);
		verify(bicycles, never()).findByFleetIdForUpdate(any());
	}

	@Test
	void movingAnUnknownBicycleIsNotFound() {
		assertFails(() -> service.moveBicycle(FLEET_ID, "hub-forum", "hub-estacao"), FleetException.NotFound.class);
	}

	/** Uma reservada já foi prometida a um estafeta; as restantes não estão (ou não ficam) num hub. */
	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "RESERVADA", "EM_USO", "SUSPEITA_AVARIA", "MANUTENCAO",
			"RETIRADA" })
	void onlyAnAvailableBicycleCanBeMoved(BicycleStatus current) {
		Bicycle bicycle = bicycleIn(current);
		Hub before = bicycle.getCurrentHub();

		assertFails(() -> service.moveBicycle(FLEET_ID, "hub-forum", "hub-estacao"), FleetException.NotAvailable.class);
		assertThat(bicycle.getCurrentHub()).isSameAs(before);
		assertThat(bicycle.getStatus()).isEqualTo(current);
	}

	/** O operador indicou uma origem que não é onde a bicicleta está: identificador errado ou vista desatualizada. */
	@Test
	void movingFromTheWrongHubIsALocationMismatch() {
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);

		assertFails(() -> service.moveBicycle(FLEET_ID, "hub-outro", "hub-estacao"), FleetException.LocationMismatch.class);
		assertThat(bicycle.getCurrentHub()).isSameAs(hub);
	}

	@Test
	void aBicycleBlockedByAFaultCannotBeMoved() {
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);
		bicycle.setFaultBlocked(true);

		assertFails(() -> service.moveBicycle(FLEET_ID, "hub-forum", "hub-estacao"), FleetException.FaultBlocked.class);
		assertThat(bicycle.getCurrentHub()).isSameAs(hub);
	}

	@Test
	void movingIntoAFullHubIsRejectedAndKeepsTheBicycleWhereItWas() {
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);
		Hub target = destination();
		when(hubs.findByIdentifierForUpdate("hub-estacao")).thenReturn(Optional.of(target));
		when(bicycles.countByCurrentHub(target)).thenReturn(2L);

		assertFails(() -> service.moveBicycle(FLEET_ID, "hub-forum", "hub-estacao"), FleetException.HubFull.class);
		assertThat(bicycle.getCurrentHub()).isSameAs(hub);
	}

	@Test
	void movingIntoAnInactiveHubIsRejected() {
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);
		Hub target = destination();
		target.deactivate();
		when(hubs.findByIdentifierForUpdate("hub-estacao")).thenReturn(Optional.of(target));

		assertFails(() -> service.moveBicycle(FLEET_ID, "hub-forum", "hub-estacao"), FleetException.HubInactive.class);
		assertThat(bicycle.getCurrentHub()).isSameAs(hub);
	}

	@Test
	void movingIntoAnUnknownHubIsNotFound() {
		bicycleIn(BicycleStatus.DISPONIVEL);

		assertFails(() -> service.moveBicycle(FLEET_ID, "hub-forum", "hub-x"), FleetException.NotFound.class);
	}

	/**
	 * Esvaziar um hub inativo é permitido: a origem nunca é bloqueada nem validada (libertar uma vaga não precisa
	 * de bloqueio, e assim dois movimentos cruzados não se esperam um ao outro).
	 */
	@Test
	void aBicycleCanLeaveAnInactiveHub() {
		hub.deactivate();
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);
		Hub target = destination();
		when(hubs.findByIdentifierForUpdate("hub-estacao")).thenReturn(Optional.of(target));

		service.moveBicycle(FLEET_ID, "hub-forum", "hub-estacao");

		assertThat(bicycle.getCurrentHub()).isSameAs(target);
		verify(hubs, never()).findByIdentifierForUpdate("hub-forum");
	}

	// ---- registar a bateria após uma troca no local (BR-INV-12) ----

	@Test
	void recordingTheBatteryStoresTheValueAndWhenItWasRecordedAndMakesTheBicycleEligible() {
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);

		BicycleView view = service.recordBattery(FLEET_ID, 80);

		assertThat(view.batteryPercent()).isEqualByComparingTo("80");
		assertThat(view.eligibleForBooking()).isTrue();
		assertThat(bicycle.getBatteryPercent()).isEqualByComparingTo("80");
		assertThat(bicycle.getBatteryUpdatedAt()).isEqualTo(NOW);
	}

	/** Só as disponíveis: as outras estão reservadas, em viagem, em manutenção ou retiradas (outros fluxos). */
	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "RESERVADA", "EM_USO", "SUSPEITA_AVARIA", "MANUTENCAO",
			"RETIRADA" })
	void theBatteryOfABicycleThatIsNotAvailableIsNotRecorded(BicycleStatus current) {
		Bicycle bicycle = bicycleIn(current);

		assertFails(() -> service.recordBattery(FLEET_ID, 80), FleetException.NotAvailable.class);
		assertThat(bicycle.getBatteryPercent()).isNull();
		assertThat(bicycle.getBatteryUpdatedAt()).isNull();
	}

	@Test
	void recordingTheBatteryOfAnUnknownBicycleIsNotFound() {
		assertFails(() -> service.recordBattery(FLEET_ID, 80), FleetException.NotFound.class);
	}

	/** A bateria é um facto sobre a bicicleta; o impedimento por avaria é que a mantém fora das reservas. */
	@Test
	void aBicycleBlockedByAFaultKeepsTheRecordedBatteryButIsNotEligible() {
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);
		bicycle.setFaultBlocked(true);

		BicycleView view = service.recordBattery(FLEET_ID, 100);

		assertThat(view.batteryPercent()).isEqualByComparingTo("100");
		assertThat(view.eligibleForBooking()).isFalse();
	}

	// ---- consulta ----

	/** Cada combinação de filtros usa a sua consulta; a filtragem em si está em {@code BicycleRepositoryTest}. */
	@Test
	void listingByStatusAndHubUsesTheCombinedQuery() {
		when(bicycles.findByStatusAndCurrentHubIdentifier(BicycleStatus.DISPONIVEL, "hub-forum"))
				.thenReturn(List.of(new Bicycle(FLEET_ID, hub)));

		assertThat(service.listBicycles(BicycleStatus.DISPONIVEL, "hub-forum")).extracting(BicycleView::fleetId)
				.containsExactly(FLEET_ID);
	}

	@Test
	void listingByStatusOnlyUsesTheStatusQuery() {
		when(bicycles.findByStatus(BicycleStatus.DISPONIVEL)).thenReturn(List.of(new Bicycle(FLEET_ID, hub)));

		assertThat(service.listBicycles(BicycleStatus.DISPONIVEL, null)).extracting(BicycleView::fleetId)
				.containsExactly(FLEET_ID);
	}

	@Test
	void listingByHubOnlyUsesTheHubQuery() {
		when(bicycles.findByCurrentHubIdentifier("hub-forum")).thenReturn(List.of(new Bicycle(FLEET_ID, hub)));

		assertThat(service.listBicycles(null, "hub-forum")).extracting(BicycleView::fleetId)
				.containsExactly(FLEET_ID);
	}

	@Test
	void listingWithoutFiltersReturnsTheWholeFleet() {
		when(bicycles.findAll()).thenReturn(List.of(new Bicycle(FLEET_ID, hub)));

		assertThat(service.listBicycles(null, null)).extracting(BicycleView::fleetId).containsExactly(FLEET_ID);
	}

	@ParameterizedTest(name = "bateria {0} % com mínimo configurado de 80 % elegível: {1}")
	@CsvSource({ "79.99, false", "80, true" })
	void eligibilityInTheViewUsesTheConfiguredMinimumBattery(String battery, boolean expected) {
		FleetService strict = new FleetService(hubs, bicycles, new FleetProperties(new BigDecimal("80")), CLOCK, event -> {});
		Bicycle bicycle = new Bicycle(FLEET_ID, hub);
		bicycle.setBatteryPercent(new BigDecimal(battery));
		when(bicycles.findByFleetId(FLEET_ID)).thenReturn(Optional.of(bicycle));

		assertThat(strict.getBicycle(FLEET_ID).eligibleForBooking()).isEqualTo(expected);
	}

	@Test
	void unknownBicycleLookupIsNotFound() {
		assertFails(() -> service.getBicycle("mober-bike-9999"), FleetException.NotFound.class);
	}

	// ---- utilitários ----

	/** Uma bicicleta no estado dado; só as que ocupam um lugar (disponível ou reservada) ficam no hub. */
	private Bicycle bicycleIn(BicycleStatus status) {
		Bicycle bicycle = new Bicycle(FLEET_ID, hub);
		bicycle.setStatus(status);
		if (status != BicycleStatus.DISPONIVEL && status != BicycleStatus.RESERVADA) {
			bicycle.setCurrentHub(null);
		}
		when(bicycles.findByFleetIdForUpdate(FLEET_ID)).thenReturn(Optional.of(bicycle));
		return bicycle;
	}

	private static void assertFails(Executable action, Class<? extends FleetException> expected) {
		assertThatThrownBy(action::execute).isInstanceOf(expected);
	}
}
