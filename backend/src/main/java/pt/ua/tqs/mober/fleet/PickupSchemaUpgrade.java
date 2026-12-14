package pt.ua.tqs.mober.fleet;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Atualiza esquemas PostgreSQL existentes após a criação das tabelas pelo Hibernate: restrições dos estados
 * ({@code pickup_attempt}, {@code deposit_authorization}) e colunas obrigatórias novas que o {@code ddl-auto=update}
 * não consegue acrescentar a tabelas com dados ({@code usage_period.distance_km}, {@code reservation.price_per_km},
 * {@code pickup_attempt.price_per_km} e {@code deposit_amount}) e o alargamento de {@code usage.price_per_km}, que o
 * Hibernate não altera. Copia ainda os valores da reserva para as tentativas que ficaram por autorizar.
 */
@Component
@DependsOn("entityManagerFactory")
class PickupSchemaUpgrade implements InitializingBean {
    private final JdbcTemplate jdbc;

    PickupSchemaUpgrade(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void afterPropertiesSet() throws IOException {
        String database = jdbc.execute((ConnectionCallback<String>) connection ->
                connection.getMetaData().getDatabaseProductName());
        if ("PostgreSQL".equals(database)) {
            jdbc.execute(new ClassPathResource("db/pickup-schema-upgrade.sql").getContentAsString(StandardCharsets.UTF_8));
        }
    }
}
