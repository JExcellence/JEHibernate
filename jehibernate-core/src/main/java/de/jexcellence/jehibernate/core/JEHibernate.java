package de.jexcellence.jehibernate.core;

import de.jexcellence.jehibernate.config.ConfigurationBuilder;
import de.jexcellence.jehibernate.config.PropertyLoader;
import de.jexcellence.jehibernate.exception.TransactionException;
import de.jexcellence.jehibernate.pool.HikariDataSourceFactory;
import de.jexcellence.jehibernate.pool.PoolHealth;
import de.jexcellence.jehibernate.repository.manager.RepositoryRegistry;
import de.jexcellence.jehibernate.scanner.EntityScanner;
import de.jexcellence.jehibernate.session.SessionContext;
import de.jexcellence.jehibernate.tenant.TenantContext;
import de.jexcellence.jehibernate.transaction.TransactionTemplate;
import jakarta.persistence.EntityManagerFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Main entry point for JEHibernate.
 * <p>
 * Sets up Hibernate with a connection pool, finds entities and repositories in the given packages, and
 * runs schema migrations if Flyway or Liquibase is on the classpath.
 * <p>
 * <b>Quick Start Example:</b>
 * <pre>{@code
 * var jeHibernate = JEHibernate.builder()
 *     .configuration(config -> config
 *         .database(DatabaseType.H2)
 *         .url("jdbc:h2:mem:testdb")
 *         .credentials("sa", "")
 *         .ddlAuto("update")
 *         .showSql(true))
 *     .scanPackages("com.example.entities", "com.example.repositories")
 *     .build();
 * 
 * var userRepo = jeHibernate.repositories().get(UserRepository.class);
 * var user = userRepo.create(new User("alice", "alice@example.com"));
 * 
 * jeHibernate.close();  // Clean shutdown
 * }</pre>
 * <p>
 * <b>Configuration from Properties:</b>
 * <pre>{@code
 * var jeHibernate = JEHibernate.fromProperties("hibernate.properties");
 * }</pre>
 * <p>
 * <b>Custom Executor:</b>
 * <pre>{@code
 * var executor = Executors.newFixedThreadPool(10);
 * var jeHibernate = JEHibernate.builder()
 *     .executor(executor)
 *     .configuration(config -> config.fromProperties(props))
 *     .scanPackages("com.example")
 *     .build();
 * }</pre>
 * <p>
 * <b>Thread Safety:</b> JEHibernate instances are thread-safe and can be shared
 * across the application. The EntityManagerFactory and ExecutorService are managed
 * internally and cleaned up on {@link #close()}.
 * <p>
 * <b>Resource Management:</b> JEHibernate implements {@link AutoCloseable} and
 * should be used with try-with-resources or explicitly closed when done.
 *
 * @author JEHibernate
 * @since 1.0
 * @see Builder
 * @see RepositoryRegistry
 * @see ConfigurationBuilder
 */

public final class JEHibernate implements AutoCloseable {
    
    private static final Logger LOGGER = LoggerFactory.getLogger(JEHibernate.class);
    private static final long SHUTDOWN_TIMEOUT_SECONDS = 10;

    private final EntityManagerFactory entityManagerFactory;
    private final RepositoryRegistry repositoryRegistry;
    private final ExecutorService executorService;
    private final boolean ownsExecutor;
    private final DataSource dataSource;
    private final boolean ownsDataSource;

    private JEHibernate(Builder builder) {
        this.ownsExecutor = builder.executorService == null;
        this.executorService = TenantContext.propagating(
            ownsExecutor ? createDefaultExecutor() : builder.executorService);

        if (builder.autoScan && builder.basePackages.length > 0) {
            Set<Class<?>> entities = EntityScanner.scan(builder.basePackages);
            builder.configurationBuilder.registerEntities(entities);
            LOGGER.info("Auto-discovered {} entities", entities.size());
        }

        this.entityManagerFactory = builder.configurationBuilder.build();
        this.dataSource = builder.configurationBuilder.getManagedDataSource();
        this.ownsDataSource = builder.configurationBuilder.ownsDataSource();
        this.repositoryRegistry = new RepositoryRegistry(this.executorService, this.entityManagerFactory);
        
        if (builder.autoScan && builder.basePackages.length > 0) {
            try {
                this.repositoryRegistry.scanAndRegister(builder.basePackages);
            } catch (RuntimeException e) {
                close();
                throw e;
            }
        }

        LOGGER.info("JEHibernate initialized successfully");
    }
    
    /**
     * Creates a new builder for configuring JEHibernate.
     * <p>
     * The builder provides a fluent API for configuration.
     *
     * @return a new Builder instance
     */
    public static Builder builder() {
        return new Builder();
    }
    
    /**
     * Creates a JEHibernate instance from a properties file.
     * <p>
     * This is a convenience method for quick setup using external configuration.
     * <p>
     * <b>Example properties file:</b>
     * <pre>
     * database.type=MYSQL
     * mysql.url=jdbc:mysql://localhost:3306/mydb
     * mysql.username=root
     * mysql.password=secret
     * hibernate.hbm2ddl.auto=update
     * </pre>
     *
     * @param propertiesFile path to the properties file
     * @return configured JEHibernate instance
     */
    public static JEHibernate fromProperties(String propertiesFile) {
        Properties props = PropertyLoader.load(propertiesFile);
        return builder()
            .configuration(config -> config.fromProperties(props))
            .build();
    }

    /**
     * Creates a JEHibernate instance from a properties file in a directory.
     * Ideal for Bukkit/Spigot plugins.
     * <p>
     * <b>Example (Bukkit plugin):</b>
     * <pre>{@code
     * var jeHibernate = JEHibernate.fromProperties(
     *     getDataFolder(), "database", "hibernate.properties"
     * );
     * // Loads: plugins/MyPlugin/database/hibernate.properties
     * }</pre>
     *
     * @param baseDir      the base directory (e.g., plugin.getDataFolder())
     * @param subPathParts path segments to the properties file
     * @return configured JEHibernate instance
     */
    public static JEHibernate fromProperties(java.io.File baseDir, String... subPathParts) {
        Properties props = PropertyLoader.load(baseDir, subPathParts);
        return builder()
            .configuration(config -> config.fromProperties(props))
            .build();
    }

    /**
     * Gets the underlying JPA EntityManagerFactory.
     * <p>
     * This can be used for advanced JPA operations or integration with
     * other frameworks.
     *
     * @return the EntityManagerFactory
     */
    public EntityManagerFactory getEntityManagerFactory() {
        return entityManagerFactory;
    }
    
    /**
     * Gets the repository registry for accessing and managing repositories.
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * var userRepo = jeHibernate.repositories().get(UserRepository.class);
     * jeHibernate.repositories().injectInto(myService);
     * }</pre>
     *
     * @return the RepositoryRegistry
     */
    public RepositoryRegistry repositories() {
        return repositoryRegistry;
    }

    /**
     * Returns a point-in-time snapshot of connection-pool health.
     * <p>
     * When JEHibernate owns a HikariCP pool, the snapshot reports live active/idle/total
     * connection counts and the number of threads waiting for a connection. When an external
     * {@link DataSource} was supplied (e.g. by Spring Boot) or the pool is not HikariCP, the
     * snapshot is {@link PoolHealth#unavailable()}.
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * PoolHealth health = jeHibernate.getPoolHealth();
     * if (health.available() && health.threadsAwaitingConnection() > 0) {
     *     LOGGER.warn("Pool saturation: {} threads waiting", health.threadsAwaitingConnection());
     * }
     * }</pre>
     *
     * @return the current pool health, never {@code null}
     */
    public PoolHealth getPoolHealth() {
        return HikariDataSourceFactory.health(dataSource);
    }

    /**
     * Returns the underlying {@link DataSource} (HikariCP pool or external).
     *
     * @return the data source backing this instance
     */
    public DataSource getDataSource() {
        return dataSource;
    }
    
    /**
     * Creates a {@link TransactionTemplate} for explicit transaction management.
     *
     * @return a new TransactionTemplate
     */
    public TransactionTemplate transactionTemplate() {
        return new TransactionTemplate(entityManagerFactory);
    }

    /**
     * Executes work within a session-scoped transaction. The EntityManager remains open
     * for the entire callback, enabling lazy loading and multiple operations.
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * User user = jeHibernate.withSession(session -> {
     *     User u = session.find(User.class, 1L).orElseThrow();
     *     u.getOrders().size(); // lazy loading works
     *     return u;
     * });
     * }</pre>
     *
     * @param <R>  the return type
     * @param work the work to execute within the session
     * @return the result of the work
     * @throws TransactionException if the transaction fails
     */
    public <R> R withSession(Function<SessionContext, R> work) {
        return transactionTemplate().execute(em -> work.apply(new SessionContext(em)));
    }

    /**
     * Executes a void action within a session-scoped transaction.
     *
     * @param work the work to execute
     */
    public void withSessionVoid(Consumer<SessionContext> work) {
        withSession(session -> {
            work.accept(session);
            return null;
        });
    }

    /**
     * Executes read-only work within a session. No transaction is started.
     * Lazy loading works within this scope.
     *
     * @param <R>  the return type
     * @param work the read-only work to execute
     * @return the result of the work
     */
    public <R> R withReadOnly(Function<SessionContext, R> work) {
        return transactionTemplate().executeReadOnly(em -> work.apply(new SessionContext(em)));
    }

    /**
     * Creates the default executor service. Uses virtual threads on Java 21+,
     * falls back to a cached thread pool on Java 17-20.
     */
    private static ExecutorService createDefaultExecutor() {
        try {
            var method = Executors.class.getMethod("newVirtualThreadPerTaskExecutor");
            LOGGER.info("Java 21+ detected — using virtual threads for async operations");
            return (ExecutorService) method.invoke(null);
        } catch (Exception e) {
            LOGGER.info("Java 17-20 detected — using cached thread pool for async operations");
            return Executors.newCachedThreadPool();
        }
    }

    /**
     * Closes JEHibernate and releases all resources.
     * <p>
     * This method:
     * <ol>
     *   <li>Shuts down the ExecutorService (if owned) and waits up to 10 seconds for running
     *       {@code *Async} operations, so that writes started just before shutdown are not lost</li>
     *   <li>Closes the EntityManagerFactory</li>
     *   <li>Closes the connection pool (if owned)</li>
     * </ol>
     * <p>
     * After calling close(), this instance should not be used anymore.
     */
    @Override
    public void close() {
        if (ownsExecutor) {
            shutDownExecutor();
        }
        if (entityManagerFactory.isOpen()) {
            entityManagerFactory.close();
            LOGGER.info("EntityManagerFactory closed");
        }
        closeDataSourceQuietly();
    }

    private void shutDownExecutor() {
        executorService.shutdown();
        try {
            if (executorService.awaitTermination(SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return;
            }
            LOGGER.warn("Async operations still running after {}s; interrupting them", SHUTDOWN_TIMEOUT_SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        executorService.shutdownNow();
    }

    /**
     * Closes the connection pool when JEHibernate owns it. Externally supplied data sources
     * are left untouched — their lifecycle belongs to the provider (e.g. Spring).
     */
    private void closeDataSourceQuietly() {
        if (!ownsDataSource || !(dataSource instanceof AutoCloseable closeable)) {
            return;
        }
        try {
            closeable.close();
            LOGGER.info("HikariCP pool closed");
        } catch (Exception e) {
            LOGGER.warn("Failed to close HikariCP pool", e);
        }
    }
    
    /**
     * Builder for configuring and creating JEHibernate instances.
     * <p>
     * Provides a fluent API for configuration with sensible defaults.
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * var jeHibernate = JEHibernate.builder()
     *     .configuration(config -> config
     *         .database(DatabaseType.POSTGRESQL)
     *         .url("jdbc:postgresql://localhost:5432/mydb")
     *         .credentials("user", "pass")
     *         .ddlAuto("validate")
     *         .batchSize(50))
     *     .scanPackages("com.example")
     *     .enableAutoScan()
     *     .build();
     * }</pre>
     */
    
    public static final class Builder {
        private final ConfigurationBuilder configurationBuilder = ConfigurationBuilder.create();
        private ExecutorService executorService;
        private boolean autoScan = true;
        private String[] basePackages = new String[0];
        
        private Builder() {
        }
        
        public Builder configuration(Consumer<ConfigurationBuilder> configurator) {
            configurator.accept(this.configurationBuilder);
            return this;
        }
        
        public Builder executor(ExecutorService executorService) {
            this.executorService = executorService;
            return this;
        }
        
        public Builder scanPackages(String... packages) {
            this.basePackages = packages;
            return this;
        }
        
        public Builder disableAutoScan() {
            this.autoScan = false;
            return this;
        }
        
        public Builder enableAutoScan() {
            this.autoScan = true;
            return this;
        }
        
        public JEHibernate build() {
            return new JEHibernate(this);
        }
    }
}
