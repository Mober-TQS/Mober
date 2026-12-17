package pt.ua.tqs.mober.fleet;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

/** O que falta dizer à bicicleta, comparando o que ela reporta com o que está na base de dados (SCRUM-300). */
class VehicleOrderTest {

	private static final String HUB = "hub-forum";

	private final Hub hub = new Hub(HUB, "Fórum", new BigDecimal("40.6412"), new BigDecimal("-8.6501"), 4);
	private Bicycle bicycle;

	@BeforeEach
	void setUp() {
		bicycle = new Bicycle("bike-1", hub);
	}

	private void outOfHub(BicycleStatus status) {
		bicycle.setStatus(status);
		bicycle.setCurrentHub(null);
	}

	private static TelemetryReading reading(Bicycle.LockState lock, String hubId, Boolean charging) {
		return new TelemetryReading("bike-1", BigDecimal.valueOf(80), Instant.parse("2026-12-15T10:00:00Z"),
				UUID.randomUUID(), null, null, lock, hubId, charging, null);
	}

	private static TelemetryReading parkedAt(String hubId) {
		return reading(Bicycle.LockState.LOCKED, hubId, true);
	}

	private static TelemetryReading riding() {
		return reading(Bicycle.LockState.UNLOCKED, null, true);
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "DISPONIVEL", "RESERVADA" })
	void aBicycleParkedWhereItShouldBeNeedsNothing(BicycleStatus status) {
		bicycle.setStatus(status);

		assertThat(VehicleOrder.missing(bicycle, parkedAt(HUB))).isEmpty();
	}

	@Test
	void aReturnedBicycleThatIsStillRidingIsParkedInTheHubOfTheReturn() {
		assertThat(VehicleOrder.missing(bicycle, riding())).containsExactly(VehicleOrder.parkAt(hub, 0));
	}

	@Test
	void aBicycleReturnedWhilePausedIsParkedToo() {
		assertThat(VehicleOrder.missing(bicycle, reading(Bicycle.LockState.LOCKED, null, true)))
				.containsExactly(VehicleOrder.parkAt(hub, 0));
	}

	@Test
	void aBicycleMovedByTheAdministratorIsParkedInTheNewHub() {
		assertThat(VehicleOrder.missing(bicycle, parkedAt("hub-estacao"))).containsExactly(VehicleOrder.parkAt(hub, 0));
	}

	@Test
	void anUnlockedBicycleAtItsOwnHubIsLockedThere() {
		assertThat(VehicleOrder.missing(bicycle, reading(Bicycle.LockState.UNLOCKED, HUB, true)))
				.containsExactly(VehicleOrder.parkAt(hub, 0));
	}

	/** A viagem é do estafeta: nem o sítio, nem o cadeado, nem o carregamento se corrigem a meio. */
	@Test
	void aBicycleInUseIsLeftAlone() {
		outOfHub(BicycleStatus.EM_USO);

		assertThat(VehicleOrder.missing(bicycle, riding())).isEmpty();
		assertThat(VehicleOrder.missing(bicycle, parkedAt(HUB))).isEmpty();
		assertThat(VehicleOrder.missing(bicycle, reading(Bicycle.LockState.UNLOCKED, null, false))).isEmpty();
	}

	/** O desbloqueio pode já ter chegado à bicicleta: estacioná-la agora estragava a viagem que vai começar. */
	@Test
	void aBicycleWithAPendingPickupIsLeftAlone() {
		bicycle.holdForPickup("pedido-1");

		assertThat(VehicleOrder.missing(bicycle, riding())).isEmpty();
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "SUSPEITA_AVARIA", "MANUTENCAO", "RETIRADA" })
	void aBicycleOutOfServiceStopsWhereItIsAndDoesNotCharge(BicycleStatus status) {
		outOfHub(status);

		assertThat(VehicleOrder.missing(bicycle, riding()))
				.containsExactly(VehicleOrder.LOCK, VehicleOrder.CHARGE_OFF);
		assertThat(VehicleOrder.missing(bicycle, parkedAt(HUB))).containsExactly(VehicleOrder.CHARGE_OFF);
		assertThat(VehicleOrder.missing(bicycle, reading(Bicycle.LockState.LOCKED, HUB, false))).isEmpty();
	}

	@ParameterizedTest
	@EnumSource(value = BicycleStatus.class, names = { "DISPONIVEL", "RESERVADA" })
	void aBicycleBackInServiceChargesAgain(BicycleStatus status) {
		bicycle.setStatus(status);

		assertThat(VehicleOrder.missing(bicycle, reading(Bicycle.LockState.LOCKED, HUB, false)))
				.containsExactly(VehicleOrder.CHARGE_ON);
	}

	/** Uma bateria sobreaquecida não pode continuar a carregar enquanto espera pelo operador. */
	@Test
	void aBicycleBlockedByAFaultStopsChargingUntilTheRepair() {
		bicycle.setFaultBlocked(true);
		assertThat(VehicleOrder.missing(bicycle, parkedAt(HUB))).containsExactly(VehicleOrder.CHARGE_OFF);
		assertThat(VehicleOrder.missing(bicycle, reading(Bicycle.LockState.LOCKED, HUB, false))).isEmpty();

		bicycle.setFaultBlocked(false);
		assertThat(VehicleOrder.missing(bicycle, reading(Bicycle.LockState.LOCKED, HUB, false)))
				.containsExactly(VehicleOrder.CHARGE_ON);
	}

	// ---- reparação ----

	private final UUID faultId = UUID.randomUUID();

	private TelemetryReading parkedWith(String faultCode) {
		return new TelemetryReading("bike-1", BigDecimal.valueOf(80), Instant.parse("2026-12-15T10:00:00Z"),
				UUID.randomUUID(), null, null, Bicycle.LockState.LOCKED, HUB, null, faultCode, faultCode == null ? null : faultId);
	}

	@Test
	void afterTheOperatorClosesTheTicketTheBicycleIsToldItWasRepaired() {
		bicycle.registerFault("BRAKE_WEAR", Instant.parse("2026-12-15T09:00:00Z"), faultId);
		bicycle.setFaultBlocked(true);
		assertThat(VehicleOrder.missing(bicycle, parkedWith("BRAKE_WEAR"))).as("ticket por fechar").isEmpty();

		bicycle.setFaultBlocked(false);
		assertThat(VehicleOrder.missing(bicycle, parkedWith("BRAKE_WEAR"))).containsExactly(VehicleOrder.clearFault(faultId));
		assertThat(VehicleOrder.missing(bicycle, parkedWith(null))).isEmpty();
	}

	/** Uma avaria que ainda não deu ticket não pode ser apagada sem ninguém a ver. */
	@Test
	void aFaultNobodyHandledIsNotCleared() {
		assertThat(VehicleOrder.missing(bicycle, parkedWith("BRAKE_WEAR"))).isEmpty();
	}

	/** Um simulador do contrato 1.0.0 não diz se carrega: não se pede o que ele não conhece. */
	@Test
	void withoutTheChargingFieldNoChargingOrderIsSent() {
		outOfHub(BicycleStatus.MANUTENCAO);

		assertThat(VehicleOrder.missing(bicycle, reading(Bicycle.LockState.LOCKED, HUB, null))).isEmpty();
	}
}
