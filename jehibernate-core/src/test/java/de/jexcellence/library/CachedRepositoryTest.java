package de.jexcellence.library;

import de.jexcellence.jehibernate.core.JEHibernate;
import de.jexcellence.jehibernate.exception.TransactionException;
import de.jexcellence.jehibernate.repository.base.AbstractCachedRepository.CacheConfig;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class CachedRepositoryTest {

    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private JEHibernate jeHibernate;
    private AuthorRepository database;
    private CachedAuthorRepository cached;
    private Statistics statistics;

    @BeforeEach
    void setUp() {
        jeHibernate = LibraryDatabase.start();
        database = jeHibernate.repositories().get(AuthorRepository.class);
        cached = new CachedAuthorRepository(executor, jeHibernate.getEntityManagerFactory());
        statistics = LibraryDatabase.statistics(jeHibernate);
    }

    @AfterEach
    void tearDown() {
        executor.shutdown();
        jeHibernate.close();
    }

    @Test
    void repeatedLookupsByIdAndKeyHitTheDatabaseOnce() {
        Long id = database.create(new Author("Ende", "DE", 5)).getId();
        statistics.clear();

        Author byKey = cached.findByKey("name", "Ende").orElseThrow();

        assertThat(cached.findByKey("name", "Ende")).containsSame(byKey);
        assertThat(cached.findByKey("Ende")).containsSame(byKey);
        assertThat(cached.findById(id)).containsSame(byKey);
        assertThat(statistics.getPrepareStatementCount()).isOne();
    }

    @Test
    void changedKeyReplacesTheOldOne() {
        Author author = cached.create(new Author("before", "DE", 1));
        Author changed = database.findByIdOrThrow(author.getId());
        changed.setName("after");
        cached.update(changed);

        assertThat(cached.findByKey("before")).isEmpty();
        assertThat(cached.findByKey("name", "before")).isEmpty();
        assertThat(cached.findByKey("after")).isPresent();
        assertThat(cached.getCachedByKey()).containsOnlyKeys("after");
    }

    @Test
    void failedUpdateEvictsSoThatARetryReadsTheCurrentRow() {
        Long id = cached.create(new Author("a", "DE", 1)).getId();
        Author changedElsewhere = database.findByIdOrThrow(id);
        changedElsewhere.setName("changed elsewhere");
        database.update(changedElsewhere);

        Author stale = cached.findByIdOrThrow(id);
        stale.setName("conflicting");
        assertThatExceptionOfType(TransactionException.class).isThrownBy(() -> cached.update(stale));

        assertThat(cached.findByIdOrThrow(id).getName()).isEqualTo("changed elsewhere");
    }

    @Test
    void deletedEntitiesLeaveBothLookups() {
        Author first = cached.create(new Author("first", "DE", 1));
        Author second = cached.create(new Author("second", "DE", 1));
        Author third = cached.create(new Author("third", "DE", 1));

        cached.delete(first.getId());
        cached.deleteEntity(second);
        cached.deleteAll(List.of(third.getId()));

        assertThat(cached.getCachedById()).isEmpty();
        assertThat(cached.findByKey("name", "first")).isEmpty();
        assertThat(cached.findById(second.getId())).isEmpty();
        assertThat(cached.findById(third.getId())).isEmpty();
    }

    @Test
    void refreshAfterWriteReloadsInTheBackground() throws Exception {
        var refreshing = new CachedAuthorRepository(executor, jeHibernate.getEntityManagerFactory(),
            CacheConfig.builder().refreshAfterWrite(Duration.ofMillis(100)).build());
        Long id = refreshing.create(new Author("before", "DE", 1)).getId();
        Author changedElsewhere = database.findByIdOrThrow(id);
        changedElsewhere.setName("after");
        database.update(changedElsewhere);

        assertThat(refreshing.findByIdOrThrow(id).getName()).isEqualTo("before");

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!refreshing.findByIdOrThrow(id).getName().equals("after") && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertThat(refreshing.findByIdOrThrow(id).getName()).isEqualTo("after");
        assertThat(refreshing.findByKey("after")).isPresent();
    }
}
