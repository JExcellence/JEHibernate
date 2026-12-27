package de.jexcellence.library;

import de.jexcellence.jehibernate.core.JEHibernate;
import de.jexcellence.jehibernate.exception.EntityNotFoundException;
import de.jexcellence.jehibernate.repository.base.EntityTypeResolver;
import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import org.hibernate.Session;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class RepositoryTest {

    private JEHibernate jeHibernate;
    private AuthorRepository authors;
    private GenreRepository genres;
    private ShelfRepository shelves;
    private Statistics statistics;

    @BeforeEach
    void setUp() {
        jeHibernate = LibraryDatabase.start();
        authors = jeHibernate.repositories().get(AuthorRepository.class);
        genres = jeHibernate.repositories().get(GenreRepository.class);
        shelves = jeHibernate.repositories().get(ShelfRepository.class);
        statistics = LibraryDatabase.statistics(jeHibernate);
    }

    @AfterEach
    void tearDown() {
        jeHibernate.close();
    }

    private List<Author> seedAuthors(int count) {
        List<Author> seed = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            seed.add(new Author("author-" + i, "DE", i));
        }
        List<Author> created = authors.createAll(seed);
        statistics.clear();
        return created;
    }

    @Test
    void updateAllLoadsCurrentStateInBulk() {
        List<Author> all = seedAuthors(100);
        all.forEach(author -> author.setName(author.getName() + "!"));

        List<Author> updated = authors.updateAll(all);

        assertThat(updated).hasSize(100).allSatisfy(author -> assertThat(author.getVersion()).isEqualTo(1));
        assertThat(authors.query().like("name", "%!").count()).isEqualTo(100);
        // One IN query to load and one prepared UPDATE; it used to be one SELECT per entity.
        assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(5);
    }

    @Test
    void saveAllHandlesNewAndExistingEntities() {
        List<Author> mixed = new ArrayList<>(seedAuthors(3));
        mixed.get(0).setName("changed");
        mixed.add(new Author("new", "DE", 9));

        List<Author> saved = authors.saveAll(mixed);

        assertThat(saved).hasSize(4).allSatisfy(author -> assertThat(author.getId()).isNotNull());
        assertThat(authors.query().listValues("name", String.class))
            .containsExactlyInAnyOrder("changed", "author-1", "author-2", "new");
    }

    @Test
    void idListsMayExceedTheDatabaseParameterLimit() {
        seedAuthors(3);
        List<Long> manyIds = LongStream.rangeClosed(1, 70_000).boxed().toList();

        assertThat(authors.findAllById(manyIds)).hasSize(3);

        authors.deleteAll(manyIds);
        assertThat(authors.count()).isZero();
    }

    @Test
    void findAllByIdKeepsTheRequestedOrderAndSkipsMissingIds() {
        seedAuthors(3);

        assertThat(authors.findAllById(List.of(3L, 99L, 1L, 3L))).extracting(Author::getId).containsExactly(3L, 1L);
    }

    @Test
    void entitiesWithoutIdentifiableCanBeSavedRepeatedly() {
        genres.save(new Genre("sf", "Sci-Fi"));
        genres.save(new Genre("sf", "Science Fiction"));
        genres.saveAll(List.of(new Genre("sf", "SF"), new Genre("fa", "Fantasy")));

        assertThat(genres.findAll()).extracting(Genre::getLabel).containsExactlyInAnyOrder("SF", "Fantasy");
        assertThat(genres.exists("fa")).isTrue();
        genres.deleteAll(List.of("fa", "sf"));
        assertThat(genres.count()).isZero();
    }

    @Test
    void newEntitiesWithAssignedIdsCanBeSaved() {
        shelves.save(new Shelf("a", "north"));
        shelves.saveAll(List.of(new Shelf("b", "north"), new Shelf("c", "south")));

        assertThat(shelves.count()).isEqualTo(3);
    }

    @Test
    void refreshReturnsTheCurrentRowForAStaleEntity() {
        Author stale = authors.create(new Author("before", "DE", 1));
        Author other = authors.findByIdOrThrow(stale.getId());
        other.setName("after");
        authors.update(other);

        assertThat(authors.refresh(stale).getName()).isEqualTo("after");

        authors.delete(stale.getId());
        assertThatExceptionOfType(EntityNotFoundException.class).isThrownBy(() -> authors.refresh(stale));
    }

    @Test
    void lazyCollectionsInASessionAreLoadedInBatches() {
        for (int i = 0; i < 40; i++) {
            authors.create(new Author("author-" + i, "DE", i).withBooks("one", "two"));
        }
        statistics.clear();

        int books = jeHibernate.withReadOnly(session ->
            session.query(Author.class).list().stream().mapToInt(author -> author.getBooks().size()).sum());

        assertThat(books).isEqualTo(80);
        // 1 for the authors + 2 batches of up to 32 collections; it used to be 41.
        assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);
    }

    @Test
    void readOnlySessionsLoadEntitiesReadOnly() {
        seedAuthors(1);

        boolean readOnly = jeHibernate.withReadOnly(session -> {
            Author author = session.find(Author.class, 1L).orElseThrow();
            return session.getEntityManager().unwrap(Session.class).isReadOnly(author);
        });

        assertThat(readOnly).isTrue();
    }

    abstract static class SwappedParameters<N, E> extends AbstractCrudRepository<E, N> {
        SwappedParameters() {
            super(null, null);
        }
    }

    static class SwappedGenreRepository extends SwappedParameters<String, Genre> {
    }

    static class SpecialGenreRepository extends SwappedGenreRepository {
    }

    @Test
    void entityTypeIsResolvedThroughAnyRepositoryHierarchy() {
        assertThat(EntityTypeResolver.resolve(SwappedGenreRepository.class)).hasValue(Genre.class);
        assertThat(EntityTypeResolver.resolve(SpecialGenreRepository.class)).hasValue(Genre.class);
        assertThat(EntityTypeResolver.resolve(SwappedParameters.class)).isEmpty();
    }
}
