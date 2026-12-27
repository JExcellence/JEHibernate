package de.jexcellence.library;

import de.jexcellence.jehibernate.config.ConfigurationBuilder;
import de.jexcellence.jehibernate.config.DatabaseType;
import de.jexcellence.jehibernate.exception.ConfigurationException;
import de.jexcellence.jehibernate.migration.MigrationConfig;
import de.jexcellence.jehibernate.migration.MigrationTool;
import de.jexcellence.jehibernate.pool.PoolConfig;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfigurationTest {

    @Test
    void databaseTypeIsParsedIndependentlyOfTheDefaultLocale() {
        Locale original = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr"));
        try {
            Properties properties = properties("database.type", "sqlite", "sqlite.url", "jdbc:sqlite:test.db",
                "jehibernate.migration.tool", "liquibase");

            ConfigurationBuilder.create().fromProperties(properties);

            assertThat(MigrationConfig.fromProperties(properties, MigrationConfig.defaults()).tool())
                .isEqualTo(MigrationTool.LIQUIBASE);
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void invalidPropertiesAreNamedInTheError() {
        ConfigurationBuilder builder = ConfigurationBuilder.create();

        assertThatExceptionOfType(ConfigurationException.class)
            .isThrownBy(() -> builder.fromProperties(properties("database.type", "mysql")))
            .withMessageContaining("mysql.url");
        assertThatExceptionOfType(ConfigurationException.class)
            .isThrownBy(() -> builder.fromProperties(properties("database.type", "mongo")))
            .withMessageContaining("mongo").withMessageContaining("POSTGRESQL");
    }

    @Test
    void changingTheDatabaseTypeChangesTheDriver() {
        ConfigurationBuilder builder = ConfigurationBuilder.create()
            .database(DatabaseType.H2)
            .database(DatabaseType.MYSQL)
            .url("jdbc:mysql://localhost/db");

        // The MySQL driver is not on this module's test classpath, so its name shows up in the failure.
        assertThatThrownBy(builder::build).hasStackTraceContaining("com.mysql.cj.jdbc.Driver");
    }

    @Test
    void suppliedDataSourceNeedsNoDatabaseSettings() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:datasource-only");

        try (var emf = ConfigurationBuilder.create().dataSource(dataSource).ddlAuto("none").build()) {
            assertThat(emf.isOpen()).isTrue();
        }
    }

    @Test
    void minimumIdleFollowsASmallMaximumPoolSize() {
        assertThat(PoolConfig.builder().maximumPoolSize(1).build().minimumIdle()).isOne();
        assertThat(PoolConfig.fromProperties(
            properties("jehibernate.pool.maximumPoolSize", "1"), PoolConfig.defaults()).minimumIdle()).isOne();
        assertThatThrownBy(() -> PoolConfig.builder().maximumPoolSize(1).minimumIdle(2).build())
            .isInstanceOf(IllegalArgumentException.class);
    }

    private static Properties properties(String... keysAndValues) {
        Properties properties = new Properties();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            properties.setProperty(keysAndValues[i], keysAndValues[i + 1]);
        }
        return properties;
    }
}
