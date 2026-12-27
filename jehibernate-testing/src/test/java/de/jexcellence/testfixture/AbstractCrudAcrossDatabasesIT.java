package de.jexcellence.testfixture;

import de.jexcellence.jehibernate.core.JEHibernate;
import de.jexcellence.jehibernate.repository.query.Keyset;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shared CRUD + query scenario run against each supported database by the concrete subclasses
 * ({@code H2CrudIT}, {@code PostgresCrudIT}, {@code MySqlCrudIT}, {@code MariaDbCrudIT}).
 * <p>
 * Abstract → not executed on its own. Container-backed subclasses skip when Docker is unavailable;
 * the H2 subclass always runs.
 */
abstract class AbstractCrudAcrossDatabasesIT {

    @Test
    void fullCrudLifecycle(JEHibernate jeHibernate) {
        var repo = jeHibernate.repositories().get(FixtureUserRepository.class);

        assertThat(repo.count()).isZero();

        FixtureUser created = repo.create(new FixtureUser("alice"));
        assertThat(created.getId()).isNotNull();           // IDENTITY generation on this DB
        assertThat(repo.findById(created.getId())).isPresent();
        assertThat(repo.count()).isEqualTo(1);

        var byName = repo.query().and("name", "alice").first();
        assertThat(byName).isPresent();
        assertThat(byName.get().getName()).isEqualTo("alice");

        repo.delete(created.getId());
        assertThat(repo.findById(created.getId())).isEmpty();
    }

    @Test
    void batchInsertAndCount(JEHibernate jeHibernate) {
        var repo = jeHibernate.repositories().get(FixtureUserRepository.class);

        repo.createAll(List.of(new FixtureUser("a"), new FixtureUser("b"), new FixtureUser("c")));
        assertThat(repo.count()).isEqualTo(3);

        var matches = repo.query().like("name", "%").list();
        assertThat(matches).hasSize(3);
    }

    /** UUID keys and batching: covers the drivers' batch-rewrite modes that H2 does not have. */
    @Test
    void bulkWritesKeepIdsAndVersions(JEHibernate jeHibernate) {
        var repo = jeHibernate.repositories().get(FixtureEventRepository.class);
        List<FixtureEvent> created = repo.createAll(events(1_200));

        created.forEach(event -> event.setPriority(event.getPriority() + 100));
        List<FixtureEvent> updated = repo.updateAll(created);

        assertThat(updated).hasSize(1_200).allSatisfy(event -> assertThat(event.getVersion()).isEqualTo(1));
        assertThat(repo.query().lessThan("priority", 100).exists()).isFalse();

        List<UUID> ids = created.stream().map(FixtureEvent::getId).toList();
        assertThat(repo.findAllById(ids)).extracting(FixtureEvent::getId).containsExactlyElementsOf(ids);
        repo.deleteAll(ids);
        assertThat(repo.count()).isZero();
    }

    /** Positions are compared by the database, whose timestamp precision and UUID order differ from Java's. */
    @Test
    void keysetPagesVisitEveryRowOnce(JEHibernate jeHibernate) {
        var repo = jeHibernate.repositories().get(FixtureEventRepository.class);
        repo.createAll(events(100));

        for (String sortField : List.of("priority", "createdAt", "id")) {
            List<UUID> visited = new ArrayList<>();
            Keyset position = null;
            do {
                var page = repo.query().orderByDesc(sortField).getPageAfter(position, 7);
                page.content().forEach(event -> visited.add(event.getId()));
                position = page.next();
            } while (position != null);

            assertThat(visited).as("sorted by %s", sortField).hasSize(100).doesNotHaveDuplicates();
        }
    }

    @Test
    void projectionsAndStreams(JEHibernate jeHibernate) {
        var repo = jeHibernate.repositories().get(FixtureEventRepository.class);
        repo.createAll(events(1_100));

        assertThat(repo.query().and("priority", 3).limit(5).listAs(EventSummary.class, "id", "name", "priority"))
            .hasSize(5).allSatisfy(summary -> assertThat(summary.priority()).isEqualTo(3));
        try (var stream = repo.query().stream()) {
            assertThat(stream.count()).isEqualTo(1_100);
        }
        assertThat(repo.query().orderBy("priority").getPage(1, 1_000).totalElements()).isEqualTo(1_100);
    }

    record EventSummary(UUID id, String name, int priority) {
    }

    private static List<FixtureEvent> events(int count) {
        return IntStream.range(0, count).mapToObj(i -> new FixtureEvent("event-" + i, i % 10)).toList();
    }
}
