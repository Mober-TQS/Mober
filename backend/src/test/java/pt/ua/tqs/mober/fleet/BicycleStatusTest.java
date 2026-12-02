package pt.ua.tqs.mober.fleet;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static pt.ua.tqs.mober.fleet.BicycleStatus.DISPONIVEL;
import static pt.ua.tqs.mober.fleet.BicycleStatus.EM_USO;
import static pt.ua.tqs.mober.fleet.BicycleStatus.MANUTENCAO;
import static pt.ua.tqs.mober.fleet.BicycleStatus.RESERVADA;
import static pt.ua.tqs.mober.fleet.BicycleStatus.RETIRADA;
import static pt.ua.tqs.mober.fleet.BicycleStatus.SUSPEITA_AVARIA;

/** As 12 transições do diagrama de estados; todas as outras 24 combinações são recusadas. */
class BicycleStatusTest {

	private static final Map<BicycleStatus, Set<BicycleStatus>> ALLOWED = Map.of(
			DISPONIVEL, Set.of(RESERVADA, EM_USO, MANUTENCAO, RETIRADA),
			RESERVADA, Set.of(DISPONIVEL, EM_USO),
			EM_USO, Set.of(DISPONIVEL, SUSPEITA_AVARIA, MANUTENCAO),
			SUSPEITA_AVARIA, Set.of(MANUTENCAO),
			MANUTENCAO, Set.of(DISPONIVEL, RETIRADA),
			RETIRADA, Set.of());

	static Stream<Arguments> everyPair() {
		return Arrays.stream(BicycleStatus.values())
				.flatMap(from -> Arrays.stream(BicycleStatus.values())
						.map(to -> arguments(from, to, ALLOWED.get(from).contains(to))));
	}

	@ParameterizedTest(name = "{0} -> {1} permitido: {2}")
	@MethodSource("everyPair")
	void transitionMatrix(BicycleStatus from, BicycleStatus to, boolean expected) {
		assertThat(from.canTransitionTo(to)).isEqualTo(expected);
	}

	@Test
	void exactlyTwelveTransitionsAreAllowed() {
		assertThat(everyPair().filter(pair -> (boolean) pair.get()[2])).hasSize(12);
	}

	@ParameterizedTest
	@EnumSource(BicycleStatus.class)
	void retiredIsFinalAndNoStateIsReachableFromIt(BicycleStatus target) {
		assertThat(RETIRADA.canTransitionTo(target)).isFalse();
	}

	@ParameterizedTest
	@EnumSource(BicycleStatus.class)
	void noStateTransitionsToItself(BicycleStatus status) {
		assertThat(status.canTransitionTo(status)).isFalse();
	}
}
