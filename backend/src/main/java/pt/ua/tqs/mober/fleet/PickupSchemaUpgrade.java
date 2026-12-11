package pt.ua.tqs.mober.fleet;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Atualiza restrições de esquemas PostgreSQL existentes após a criação das tabelas pelo Hibernate. */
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
