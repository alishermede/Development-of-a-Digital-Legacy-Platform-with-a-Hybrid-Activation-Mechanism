package kz.dlp;

import java.util.List;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One PostgreSQL 18 container for the whole test run, shared by every application context that imports this class.
 *
 * <p>The container is not a Spring bean on purpose. Spring Boot stops a container bean when its context closes, and
 * a context can close in the middle of a run ({@code @DirtiesContext}, or the context cache dropping an old context);
 * the other contexts would lose their database. Testcontainers removes the container when the JVM exits.
 *
 * <p>All contexts share one database. Flyway migrates it once; tests that write data use their own random keys.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:18-alpine"));

    static {
        // Every cached context keeps a pool of 10 connections, and the default of 100 is not enough for all of them.
        POSTGRES.setCommand("postgres", "-c", "fsync=off", "-c", "max_connections=200");
        POSTGRES.start();
    }

    @Bean
    DynamicPropertyRegistrar postgresProperties() {
        return registry -> {
            registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
            registry.add("spring.datasource.username", POSTGRES::getUsername);
            registry.add("spring.datasource.password", POSTGRES::getPassword);
        };
    }

    /** The same database as arguments for a server that a test starts by itself. */
    public static List<String> arguments() {
        return List.of("--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword());
    }
}
