package de.jexcellence.library;

import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Hibernate reads {@code /hibernate.properties} from the classpath root into every session factory of
 * the application, also those JEHibernate has nothing to do with. The jar must therefore not ship one:
 * up to 4.2.1 it did, which switched {@code hbm2ddl.auto=update} on for unrelated persistence units.
 */
class ConsumerClasspathTest {

    @Test
    void jarDoesNotConfigureOtherSessionFactories() {
        try (var registry = new StandardServiceRegistryBuilder().build()) {
            assertThat(registry.requireService(ConfigurationService.class).getSettings())
                .doesNotContainKeys("hibernate.hbm2ddl.auto", "hibernate.jdbc.batch_size");
        }
    }

    @Test
    void jarDoesNotConfigureLogging() {
        assertThat(getClass().getResource("/log4j.properties")).isNull();
    }
}
