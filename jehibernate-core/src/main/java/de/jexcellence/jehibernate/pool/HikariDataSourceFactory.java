package de.jexcellence.jehibernate.pool;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import de.jexcellence.jehibernate.config.DatabaseConfig;
import de.jexcellence.jehibernate.config.DatabaseType;

import javax.sql.DataSource;
import java.util.Map;

/**
 * Builds and inspects the HikariCP {@link DataSource} that JEHibernate owns.
 * <p>
 * JEHibernate deliberately owns the {@link HikariDataSource} (handed to Hibernate via
 * {@code DatasourceConnectionProviderImpl}) rather than letting Hibernate instantiate the pool
 * through {@code HikariCPConnectionProvider}. Owning the instance is the only way to satisfy all
 * three connection-pool acceptance criteria with one wiring: direct {@code getPoolHealth()} metrics,
 * deterministic shutdown, and reuse of an externally supplied {@code DataSource} (Spring Boot).
 *
 * @since 4.0
 */
public final class HikariDataSourceFactory {

    /**
     * Without these, Connector/J parses every statement anew and sends a JDBC batch as one round trip
     * per row.
     */
    private static final Map<String, String> MYSQL_DRIVER_DEFAULTS = Map.of(
        "cachePrepStmts", "true",
        "prepStmtCacheSize", "250",
        "prepStmtCacheSqlLimit", "2048",
        "rewriteBatchedStatements", "true"
    );

    /** Lets pgjdbc merge a batch of inserts into multi-row {@code VALUES} statements. */
    private static final Map<String, String> POSTGRESQL_DRIVER_DEFAULTS = Map.of(
        "reWriteBatchedInserts", "true"
    );

    private HikariDataSourceFactory() {
    }

    /**
     * Creates a configured {@link HikariDataSource} from the database and pool settings.
     * <p>
     * For MySQL and PostgreSQL, statement caching and batch rewriting are switched on in the driver.
     * A parameter that is present in the JDBC URL takes precedence.
     *
     * @param database the JDBC connection identity (URL, driver, credentials)
     * @param pool     the pool tuning parameters
     * @return a started HikariCP data source
     */
    public static HikariDataSource create(DatabaseConfig database, PoolConfig pool) {
        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("JEHibernate-" + database.type().name());
        hikari.setJdbcUrl(database.url());
        hikari.setDriverClassName(database.driver());

        if (database.username() != null) {
            hikari.setUsername(database.username());
        }
        if (database.password() != null) {
            hikari.setPassword(database.password());
        }

        hikari.setMaximumPoolSize(pool.maximumPoolSize());
        hikari.setMinimumIdle(pool.minimumIdle());
        hikari.setIdleTimeout(pool.idleTimeoutMillis());
        hikari.setConnectionTimeout(pool.connectionTimeoutMillis());
        hikari.setMaxLifetime(pool.maxLifetimeMillis());
        hikari.setLeakDetectionThreshold(pool.leakDetectionThresholdMillis());
        hikari.setValidationTimeout(pool.validationTimeoutMillis());

        // Hibernate manages transaction boundaries itself (begin/commit), and JEHibernate sets
        // hibernate.connection.provider_disables_autocommit=true to tell it the pool already disabled
        // autocommit. That contract must hold: with HikariCP's default autoCommit=true, Hibernate would
        // commit against an autocommit connection, which PostgreSQL and MySQL reject
        // ("Cannot commit when autoCommit is enabled"). H2 tolerates it, so the mismatch only surfaces
        // on real databases. Disabling it here is what makes the owned pool correct everywhere.
        hikari.setAutoCommit(false);

        driverDefaults(database.type()).forEach((name, value) -> {
            if (!database.url().contains(name + "=")) {
                hikari.addDataSourceProperty(name, value);
            }
        });

        return new HikariDataSource(hikari);
    }

    private static Map<String, String> driverDefaults(DatabaseType type) {
        return switch (type) {
            case MYSQL -> MYSQL_DRIVER_DEFAULTS;
            case POSTGRESQL -> POSTGRESQL_DRIVER_DEFAULTS;
            default -> Map.of();
        };
    }

    /**
     * Reads a live health snapshot from any {@link DataSource}.
     * <p>
     * Returns {@link PoolHealth#unavailable()} when the data source is not a HikariCP pool
     * or its MX bean is not yet registered.
     *
     * @param dataSource the data source to inspect (may be {@code null})
     * @return a health snapshot, never {@code null}
     */
    public static PoolHealth health(DataSource dataSource) {
        if (!(dataSource instanceof HikariDataSource hikari)) {
            return PoolHealth.unavailable();
        }
        HikariPoolMXBean mxBean = hikari.getHikariPoolMXBean();
        if (mxBean == null) {
            return PoolHealth.unavailable();
        }
        return new PoolHealth(
            mxBean.getActiveConnections(),
            mxBean.getIdleConnections(),
            mxBean.getTotalConnections(),
            mxBean.getThreadsAwaitingConnection(),
            true
        );
    }
}
