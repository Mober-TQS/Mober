package pt.ua.tqs.mober.fleet;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static pt.ua.tqs.mober.fleet.BicycleStatus.DISPONIVEL;
import static pt.ua.tqs.mober.fleet.BicycleStatus.EM_USO;
import static pt.ua.tqs.mober.fleet.BicycleStatus.MANUTENCAO;
import static pt.ua.tqs.mober.fleet.BicycleStatus.RESERVADA;
import static pt.ua.tqs.mober.fleet.BicycleStatus.RETIRADA;
import static pt.ua.tqs.mober.fleet.BicycleStatus.SUSPEITA_AVARIA;

/**
 * Máquina de estados contra o diagrama da equipa (docs/base_de_dados/estados-bicicleta/estados-bicicleta.mmd).
 *
 * <p>As transições esperadas estão escritas aqui, à mão, e não lidas de {@link BicycleStatus}: o teste é um
 * oráculo independente. Se a expectativa viesse do próprio código, uma transição acrescentada por engano
 * (por exemplo {@code EM_USO -> RETIRADA}) passava a ser "esperada" e nenhum teste falhava.
 */
class BicycleStatusTest {

	private record Transition(BicycleStatus from, BicycleStatus to, String event) {
	}

	/** As 12 setas do diagrama, com o evento que as dispara. */
	private static final List<Transition> DIAGRAM = List.of(
			new Transition(DISPONIVEL, RESERVADA, "Reserva confirmada"),
			new Transition(RESERVADA, DISPONIVEL, "Cancelamento ou expiração"),
			new Transition(DISPONIVEL, EM_USO, "Levantamento direto"),
			new Transition(RESERVADA, EM_USO, "Levantamento da reserva"),
			new Transition(EM_USO, DISPONIVEL, "Devolução no hub"),
			new Transition(EM_USO, SUSPEITA_AVARIA, "Reporte durante utilização"),
			new Transition(SUSPEITA_AVARIA, MANUTENCAO, "Recolha e intervenção"),
			new Transition(DISPONIVEL, MANUTENCAO, "Intervenção ou recolha pelo operador"),
			new Transition(EM_USO, MANUTENCAO, "Recolha confirmada por não devolução"),
			new Transition(MANUTENCAO, DISPONIVEL, "Reparação e colocação no hub"),
			new Transition(DISPONIVEL, RETIRADA, "Retirada da frota"),
			new Transition(MANUTENCAO, RETIRADA, "Retirada da frota"));

	private static boolean inDiagram(BicycleStatus from, BicycleStatus to) {
		return DIAGRAM.stream().anyMatch(t -> t.from() == from && t.to() == to);
	}

	static Stream<Arguments> diagramTransitions() {
		return DIAGRAM.stream().map(t -> arguments(t.from(), t.to(), t.event()));
	}

	static Stream<Arguments> transitionsOutsideTheDiagram() {
		return Arrays.stream(BicycleStatus.values())
				.flatMap(from -> Arrays.stream(BicycleStatus.values()).map(to -> arguments(from, to)))
				.filter(pair -> !inDiagram((BicycleStatus) pair.get()[0], (BicycleStatus) pair.get()[1]));
	}

	@ParameterizedTest(name = "{0} -> {1} ({2}) é permitida")
	@MethodSource("diagramTransitions")
	void everyTransitionOfTheDiagramIsAllowed(BicycleStatus from, BicycleStatus to) {
		assertThat(from.canTransitionTo(to)).isTrue();
	}

	/** Inclui RETIRADA -> qualquer estado (estado final) e qualquer estado -> ele próprio. */
	@ParameterizedTest(name = "{0} -> {1} é recusada")
	@MethodSource("transitionsOutsideTheDiagram")
	void everyOtherTransitionIsRejected(BicycleStatus from, BicycleStatus to) {
		assertThat(from.canTransitionTo(to)).isFalse();
	}

	/** Conta sobre o código, não sobre a lista acima: falha se o enum ganhar ou perder uma transição. */
	@Test
	void theCodeAllowsExactlyTheTwelveTransitionsOfTheDiagram() {
		long allowedByTheCode = Arrays.stream(BicycleStatus.values())
				.flatMap(from -> Arrays.stream(BicycleStatus.values()).filter(from::canTransitionTo))
				.count();

		assertThat(DIAGRAM).hasSize(12);
		assertThat(allowedByTheCode).isEqualTo(DIAGRAM.size());
	}
}
