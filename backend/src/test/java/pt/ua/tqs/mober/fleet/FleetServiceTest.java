package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import pt.ua.tqs.mober.fleet.FleetService.BicycleView;
import pt.ua.tqs.mober.fleet.FleetService.HubView;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Regras BR-INV-01 a BR-INV-07 e BR-INV-10, sem base de dados. */
@ExtendWith(MockitoExtension.class)
class FleetServiceTest {

	private static final BigDecimal LAT = new BigDecimal("40.6412");
	private static final BigDecimal LON = new BigDecimal("-8.6501");

	@Mock
	HubRepository hubs;

	@Mock
	BicycleRepository bicycles;

	FleetService service;
	Hub hub;

	@BeforeEach
	void setUp() {
		service = new FleetService(hubs, bicycles, new FleetProperties(new BigDecimal("75")));
		hub = new Hub("hub-forum", "Forum Aveiro", LAT, LON, 3);
	}

	// ---- hubs (BR-INV-01) ----

	@Test
	void createsAHubWithAllItsSlotsFree() {
		HubView created = service.createHub("hub-forum", "  Forum Aveiro ", LAT, LON, 3);

		assertThat(created.identifier()).isEqualTo("hub-forum");
		assertThat(created.name()).isEqualTo("Forum Aveiro");
		assertThat(created.active()).isTrue();
		assertThat(created.occupied()).isZero();
		assertThat(created.freeSlots()).isEqualTo(3);
		verify(hubs).saveAndFlush(any(Hub.class));
	}

	@Test
	void rejectsADuplicateHubIdentifier() {
		when(hubs.existsByIdentifier("hub-forum")).thenReturn(true);

		assertStatus(() -> service.createHub("hub-forum", "Outro", LAT, LON, 3), HttpStatus.CONFLICT);
		verify(hubs, never()).saveAndFlush(any());
	}

	@Test
	void rejectsADuplicateHubNameIgnoringCase() {
		when(hubs.existsByNameKey("forum aveiro")).thenReturn(true);

		assertStatus(() -> service.createHub("hub-novo", "FORUM AVEIRO", LAT, LON, 3), HttpStatus.CONFLICT);
		verify(hubs, never()).saveAndFlush(any());
	}

	@Test
	void reportsOccupancyAndFreeSlotsOfAHub() {
		when(hubs.findByIdentifier("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(2L);

		HubView view = service.getHub("hub-forum");

		assertThat(view.occupied()).isEqualTo(2);
		assertThat(view.freeSlots()).isEqualTo(1);
	}

	@Test
	void unknownHubIsNotFound() {
		assertStatus(() -> service.getHub("hub-x"), HttpStatus.NOT_FOUND);
	}

	// ---- registo de bicicletas (BR-INV-02 a BR-INV-04) ----

	@Test
	void registersABicycleInAHubWithAFreeSlot() {
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(2L); // capacidade 3: a última vaga

		BicycleView created = service.registerBicycle("mober-bike-0001", "hub-forum");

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

		assertStatus(() -> service.registerBicycle("mober-bike-0001", "hub-forum"), HttpStatus.CONFLICT);
		verify(bicycles, never()).saveAndFlush(any());
	}

	@Test
	void rejectsABicycleForAnUnknownHub() {
		assertStatus(() -> service.registerBicycle("mober-bike-0001", "hub-x"), HttpStatus.NOT_FOUND);
	}

	@Test
	void rejectsABicycleForAnInactiveHub() {
		Hub inactive = mock(Hub.class);
		when(inactive.isActive()).thenReturn(false);
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(inactive));

		assertStatus(() -> service.registerBicycle("mober-bike-0001", "hub-forum"), HttpStatus.CONFLICT);
	}

	@Test
	void rejectsADuplicateFleetId() {
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.existsByFleetId("mober-bike-0001")).thenReturn(true);

		assertStatus(() -> service.registerBicycle("mober-bike-0001", "hub-forum"), HttpStatus.CONFLICT);
		verify(bicycles, never()).saveAndFlush(any());
	}

	// ---- estados que o administrador não pode pedir (BR-INV-10) ----

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "RESERVADA", "EM_USO", "SUSPEITA_AVARIA" })
	void rejectsStatesThatBelongToOtherFlows(BicycleStatus target) {
		assertStatus(() -> service.changeStatus("mober-bike-0001", target, null), HttpStatus.BAD_REQUEST);
	}

	@Test
	void unknownBicycleIsNotFound() {
		assertStatus(() -> service.changeStatus("mober-bike-0001", BicycleStatus.RETIRADA, null),
				HttpStatus.NOT_FOUND);
	}

	// ---- desativar (BR-INV-05) ----

	@Test
	void deactivatingAnAvailableBicycleFreesItsSlot() {
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);

		BicycleView view = service.changeStatus("mober-bike-0001", BicycleStatus.MANUTENCAO, null);

		assertThat(view.status()).isEqualTo(BicycleStatus.MANUTENCAO);
		assertThat(view.hubIdentifier()).isNull();
		assertThat(bicycle.getCurrentHub()).isNull();
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "RESERVADA", "EM_USO", "SUSPEITA_AVARIA", "MANUTENCAO",
			"RETIRADA" })
	void onlyAnAvailableBicycleCanBeDeactivated(BicycleStatus current) {
		bicycleIn(current);

		assertStatus(() -> service.changeStatus("mober-bike-0001", BicycleStatus.MANUTENCAO, null),
				HttpStatus.CONFLICT);
	}

	// ---- ativar (BR-INV-06) ----

	@Test
	void activatingPlacesTheBicycleInAHubWithAFreeSlot() {
		Bicycle bicycle = bicycleIn(BicycleStatus.MANUTENCAO);
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(2L);

		BicycleView view = service.changeStatus("mober-bike-0001", BicycleStatus.DISPONIVEL, "hub-forum");

		assertThat(view.status()).isEqualTo(BicycleStatus.DISPONIVEL);
		assertThat(view.hubIdentifier()).isEqualTo("hub-forum");
		assertThat(bicycle.getCurrentHub()).isSameAs(hub);
	}

	@Test
	void activatingRequiresADestinationHub() {
		bicycleIn(BicycleStatus.MANUTENCAO);

		assertStatus(() -> service.changeStatus("mober-bike-0001", BicycleStatus.DISPONIVEL, null),
				HttpStatus.BAD_REQUEST);
		assertStatus(() -> service.changeStatus("mober-bike-0001", BicycleStatus.DISPONIVEL, " "),
				HttpStatus.BAD_REQUEST);
	}

	@Test
	void activatingIntoAFullHubIsRejectedAndKeepsTheBicycleInMaintenance() {
		Bicycle bicycle = bicycleIn(BicycleStatus.MANUTENCAO);
		when(hubs.findByIdentifierForUpdate("hub-forum")).thenReturn(Optional.of(hub));
		when(bicycles.countByCurrentHub(hub)).thenReturn(3L);

		assertStatus(() -> service.changeStatus("mober-bike-0001", BicycleStatus.DISPONIVEL, "hub-forum"),
				HttpStatus.CONFLICT);
		assertThat(bicycle.getStatus()).isEqualTo(BicycleStatus.MANUTENCAO);
		assertThat(bicycle.getCurrentHub()).isNull();
	}

	@Test
	void activatingIntoAnUnknownHubIsNotFound() {
		bicycleIn(BicycleStatus.MANUTENCAO);

		assertStatus(() -> service.changeStatus("mober-bike-0001", BicycleStatus.DISPONIVEL, "hub-x"),
				HttpStatus.NOT_FOUND);
	}

	@Test
	void activatingIsRejectedWhileAFaultBlocksTheBicycle() {
		Bicycle bicycle = bicycleIn(BicycleStatus.MANUTENCAO);
		bicycle.setFaultBlocked(true);

		assertStatus(() -> service.changeStatus("mober-bike-0001", BicycleStatus.DISPONIVEL, "hub-forum"),
				HttpStatus.CONFLICT);
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "DISPONIVEL", "RESERVADA", "EM_USO", "SUSPEITA_AVARIA",
			"RETIRADA" })
	void onlyABicycleInMaintenanceCanBeActivatedByTheAdministrator(BicycleStatus current) {
		bicycleIn(current);

		assertStatus(() -> service.changeStatus("mober-bike-0001", BicycleStatus.DISPONIVEL, "hub-forum"),
				HttpStatus.CONFLICT);
	}

	// ---- retirar (BR-INV-07) ----

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "DISPONIVEL", "MANUTENCAO" })
	void retiringFreesTheSlotAndIsFinal(BicycleStatus current) {
		Bicycle bicycle = bicycleIn(current);

		BicycleView view = service.changeStatus("mober-bike-0001", BicycleStatus.RETIRADA, null);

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

		assertStatus(() -> service.changeStatus("mober-bike-0001", BicycleStatus.RETIRADA, null),
				HttpStatus.CONFLICT);
		assertThat(bicycle.getStatus()).isEqualTo(current);
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "DISPONIVEL", "MANUTENCAO" })
	void aRetiredBicycleNeverComesBack(BicycleStatus target) {
		bicycleIn(BicycleStatus.RETIRADA);

		assertStatus(() -> service.changeStatus("mober-bike-0001", target, "hub-forum"), HttpStatus.CONFLICT);
	}

	// ---- consulta ----

	@Test
	void listsBicyclesFilteredByStatusAndHub() {
		Bicycle bicycle = new Bicycle("mober-bike-0001", hub);
		when(bicycles.findByStatusAndCurrentHubIdentifier(BicycleStatus.DISPONIVEL, "hub-forum"))
				.thenReturn(List.of(bicycle));
		when(bicycles.findByStatus(BicycleStatus.RETIRADA)).thenReturn(List.of());
		when(bicycles.findByCurrentHubIdentifier("hub-forum")).thenReturn(List.of(bicycle));
		when(bicycles.findAll()).thenReturn(List.of(bicycle));

		assertThat(service.listBicycles(BicycleStatus.DISPONIVEL, "hub-forum")).hasSize(1);
		assertThat(service.listBicycles(BicycleStatus.RETIRADA, null)).isEmpty();
		assertThat(service.listBicycles(null, "hub-forum")).hasSize(1);
		assertThat(service.listBicycles(null, null)).hasSize(1);
	}

	@ParameterizedTest(name = "bateria {0} % com mínimo configurado de 80 % elegível: {1}")
	@CsvSource({ "79.99, false", "80, true" })
	void eligibilityInTheViewUsesTheConfiguredMinimumBattery(String battery, boolean expected) {
		FleetService strict = new FleetService(hubs, bicycles, new FleetProperties(new BigDecimal("80")));
		Bicycle bicycle = bicycleIn(BicycleStatus.DISPONIVEL);
		bicycle.setBatteryPercent(new BigDecimal(battery));

		assertThat(strict.getBicycle("mober-bike-0001").eligibleForBooking()).isEqualTo(expected);
	}

	@Test
	void unknownBicycleLookupIsNotFound() {
		assertStatus(() -> service.getBicycle("mober-bike-9999"), HttpStatus.NOT_FOUND);
	}

	// ---- utilitários ----

	/** Uma bicicleta no estado dado; só as que ocupam um lugar ficam associadas ao hub. */
	private Bicycle bicycleIn(BicycleStatus status) {
		Bicycle bicycle = new Bicycle("mober-bike-0001", hub);
		bicycle.setStatus(status);
		if (status == BicycleStatus.MANUTENCAO || status == BicycleStatus.RETIRADA
				|| status == BicycleStatus.EM_USO || status == BicycleStatus.SUSPEITA_AVARIA) {
			bicycle.setCurrentHub(null);
		}
		when(bicycles.findByFleetId("mober-bike-0001")).thenReturn(Optional.of(bicycle));
		return bicycle;
	}

	private static void assertStatus(Executable action, HttpStatus expected) {
		assertThatThrownBy(action::execute).isInstanceOfSatisfying(ResponseStatusException.class,
				e -> assertThat(e.getStatusCode()).isEqualTo(expected));
	}
}
