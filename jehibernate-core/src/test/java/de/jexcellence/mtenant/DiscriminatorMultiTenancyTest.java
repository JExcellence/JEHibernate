package de.jexcellence.mtenant;

import de.jexcellence.jehibernate.config.DatabaseType;
import de.jexcellence.jehibernate.core.JEHibernate;
import de.jexcellence.jehibernate.entity.base.LongIdEntity;
import de.jexcellence.jehibernate.migration.MigrationConfig;
import de.jexcellence.jehibernate.migration.MigrationTool;
import de.jexcellence.jehibernate.pool.PoolHealth;
import de.jexcellence.jehibernate.repository.base.AbstractCachedRepository;
import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import de.jexcellence.jehibernate.tenant.MultiTenancyConfig;
import de.jexcellence.jehibernate.tenant.TenantContext;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Table;
import org.hibernate.annotations.TenantId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ForkJoinPool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Entity
@Table(name = "tenant_note")
class TenantNote extends LongIdEntity {

    @TenantId
    private String tenantId;

    private String text;

    protected TenantNote() {}

    TenantNote(String text) {
        this.text = text;
    }

    String getTenantId() { return tenantId; }
    String getText() { return text; }
}

class TenantNoteRepository extends AbstractCrudRepository<TenantNote, Long> {
    TenantNoteRepository(ExecutorService executor, EntityManagerFactory emf, Class<TenantNote> entityClass) {
        super(executor, emf, entityClass);
    }
}

class CachedTenantNoteRepository extends AbstractCachedRepository<TenantNote, Long, String> {
    CachedTenantNoteRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf, TenantNote::getText);
    }

    CachedTenantNoteRepository(ExecutorService executor, EntityManagerFactory emf, Duration refreshAfterWrite) {
        super(executor, emf, TenantNote::getText, CacheConfig.builder().refreshAfterWrite(refreshAfterWrite).build());
    }
}

/**
 * Acceptance for the DISCRIMINATOR strategy:
 * <ul>
 *   <li>two tenants share one entity class; tenant A's rows are invisible to tenant B;</li>
 *   <li>a forgotten tenant context throws (leak guard) instead of leaking across tenants;</li>
 *   <li>tenant switch within one thread via try-with-resources restores cleanly;</li>
 *   <li>the connection pool is shared across tenants (no pool-per-tenant).</li>
 * </ul>
 * Entities live in their own package so the {@code @TenantId} mapping never leaks into other test
 * suites' package scans.
 */
class DiscriminatorMultiTenancyTest {

    private static final MigrationConfig MIGRATION_OFF =
        new MigrationConfig(false, MigrationTool.NONE, "classpath:db/migration");

    private JEHibernate jeHibernate;
    private TenantNoteRepository noteRepo;

    @BeforeEach
    void setUp() {
        jeHibernate = JEHibernate.builder()
            .configuration(config -> config
                .database(DatabaseType.H2)
                .url("jdbc:h2:mem:disctenant;DB_CLOSE_DELAY=-1")
                .credentials("sa", "")
                .ddlAuto("create-drop")
                .migration(MIGRATION_OFF)
                .multiTenancy(MultiTenancyConfig.discriminator()))
            .scanPackages("de.jexcellence.mtenant")
            .build();

        noteRepo = jeHibernate.repositories().get(TenantNoteRepository.class);
    }

    @AfterEach
    void tearDown() {
        if (jeHibernate != null) {
            jeHibernate.close();
        }
    }

    @Test
    void tenantsAreIsolated() {
        try (var ignored = TenantContext.open("acme")) {
            noteRepo.create(new TenantNote("acme note"));
        }
        try (var ignored = TenantContext.open("globex")) {
            noteRepo.create(new TenantNote("globex note"));
        }

        try (var ignored = TenantContext.open("acme")) {
            var notes = noteRepo.findAll();
            assertThat(notes).extracting(TenantNote::getText).containsExactly("acme note");
            assertThat(notes).allMatch(n -> "acme".equals(n.getTenantId()));
        }
        try (var ignored = TenantContext.open("globex")) {
            assertThat(noteRepo.findAll()).extracting(TenantNote::getText).containsExactly("globex note");
        }
    }

    @Test
    void missingTenantContextThrows() {
        // Strict resolver refuses to run untenanted — exception, not a silent cross-tenant read.
        assertThatThrownBy(noteRepo::findAll).isInstanceOf(Exception.class);
    }

    @Test
    void threadSwitchRestoresPreviousTenant() {
        assertThat(TenantContext.currentOrNull()).isNull();
        try (var outer = TenantContext.open("acme")) {
            assertThat(TenantContext.currentOrNull()).isEqualTo("acme");
            try (var inner = TenantContext.open("globex")) {
                assertThat(TenantContext.currentOrNull()).isEqualTo("globex");
            }
            assertThat(TenantContext.currentOrNull()).isEqualTo("acme");
        }
        assertThat(TenantContext.currentOrNull()).isNull();
    }

    @Test
    void poolIsSharedAcrossTenants() {
        try (var ignored = TenantContext.open("acme")) {
            noteRepo.create(new TenantNote("a"));
        }
        try (var ignored = TenantContext.open("globex")) {
            noteRepo.create(new TenantNote("b"));
        }
        PoolHealth health = jeHibernate.getPoolHealth();
        assertThat(health.available()).isTrue();
        // One shared pool, bounded by the default maximumPoolSize (10) — not one pool per tenant.
        assertThat(health.totalConnections()).isBetween(0, 10);
    }

    @Test
    void asyncOperationsUseTheTenantOfTheCaller() {
        try (var ignored = TenantContext.open("acme")) {
            noteRepo.createAsync(new TenantNote("acme note")).join();
        }
        CompletableFuture<List<TenantNote>> globexNotes;
        try (var ignored = TenantContext.open("globex")) {
            noteRepo.createAsync(new TenantNote("globex note")).join();
            globexNotes = noteRepo.query().listAsync();
        }

        assertThat(globexNotes.join()).extracting(TenantNote::getText).containsExactly("globex note");
        assertThat(noteRepo.findAllAsync()).failsWithin(Duration.ofSeconds(10));
    }

    @Test
    void cachedEntitiesAreInvisibleToOtherTenants() {
        var cached = jeHibernate.repositories().get(CachedTenantNoteRepository.class);
        Long acmeId;
        try (var ignored = TenantContext.open("acme")) {
            acmeId = cached.create(new TenantNote("shared key")).getId();
            assertThat(cached.findById(acmeId)).isPresent();
        }
        try (var ignored = TenantContext.open("globex")) {
            assertThat(cached.findById(acmeId)).isEmpty();
            assertThat(cached.findByKey("shared key")).isEmpty();
            assertThat(cached.findByKey("text", "shared key")).isEmpty();
            assertThat(cached.getCachedById()).isEmpty();
        }
    }

    @Test
    void backgroundRefreshReloadsWithinTheTenant() throws InterruptedException {
        var refreshing = new CachedTenantNoteRepository(ForkJoinPool.commonPool(),
            jeHibernate.getEntityManagerFactory(), Duration.ofMillis(50));
        try (var ignored = TenantContext.open("acme")) {
            TenantNote note = refreshing.create(new TenantNote("before"));
            jeHibernate.transactionTemplate().executeVoid(em ->
                em.createQuery("update TenantNote set text = 'after'").executeUpdate());

            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (!refreshing.findByIdOrThrow(note.getId()).getText().equals("after")
                && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            assertThat(refreshing.findByIdOrThrow(note.getId()).getText()).isEqualTo("after");
        }
    }
}
