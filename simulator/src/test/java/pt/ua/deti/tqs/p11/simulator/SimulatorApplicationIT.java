package pt.ua.deti.tqs.p11.simulator;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import pt.ua.deti.tqs.p11.simulator.command.CommandService;
import pt.ua.deti.tqs.p11.simulator.config.ScenarioConfig;
import pt.ua.deti.tqs.p11.simulator.engine.SimulationRunner;
import pt.ua.deti.tqs.p11.simulator.mqtt.MqttCommandSubscriber;
import pt.ua.deti.tqs.p11.simulator.rate.MeteredTelemetryPublisher;
import pt.ua.deti.tqs.p11.simulator.rate.RateReporter;
import pt.ua.deti.tqs.p11.simulator.telemetry.TelemetryPublisher;

@SpringBootTest
class SimulatorApplicationIT {

  @Autowired private ApplicationContext context;
  @Autowired private ScenarioConfig scenario;

  @Test
  void applicationContext_starts_withTheApplicationClass() {
    assertThat(context.getBeansOfType(SimulatorApplication.class)).hasSize(1);
  }

  @Test
  void applicationContext_withoutConfiguration_runsTheMoberScenarioFromTheClasspath() {
    assertThat(scenario.fleetId()).isEqualTo("mober-fleet-01");
    assertThat(scenario.hubs()).hasSize(6);
    assertThat(scenario.vehicles()).hasSize(20);
  }

  @Test
  void applicationContext_startsTheSimulationRunner() {
    assertThat(context.getBean(SimulationRunner.class).isRunning()).isTrue();
  }

  @Test
  void applicationContext_listensForThePlatformsCommands() {
    assertThat(context.getBeansOfType(CommandService.class)).hasSize(1);
    assertThat(context.getBeansOfType(MqttCommandSubscriber.class)).hasSize(1);
  }

  @Test
  void applicationContext_measuresAndReportsTheEmissionRate() {
    assertThat(context.getBean(TelemetryPublisher.class))
        .isInstanceOf(MeteredTelemetryPublisher.class);
    assertThat(context.getBean(RateReporter.class).isRunning()).isTrue();
  }
}
