package pt.ua.tqs.mober.fleet;

import java.time.Instant;
import java.util.UUID;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@TestConfiguration(proxyBeanMethods = false)
public class PickupMqttTestConfig {
    @Bean
    @Primary
    MqttUnlockAdapter confirmedUnlocks() {
        var mqtt = mock(MqttUnlockAdapter.class);
        when(mqtt.unlock(anyString(), any(UUID.class), any(Instant.class)))
                .thenReturn(new MqttUnlockAdapter.Result(MqttUnlockAdapter.Status.COMPLETED, null));
        return mqtt;
    }
}
