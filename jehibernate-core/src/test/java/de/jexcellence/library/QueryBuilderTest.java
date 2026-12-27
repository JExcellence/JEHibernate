package de.jexcellence.library;

import de.jexcellence.jehibernate.core.JEHibernate;
import de.jexcellence.jehibernate.repository.query.Keyset;
import de.jexcellence.jehibernate.repository.query.QueryBuilder;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

class QueryBuilderTest {

    private JEHibernate jeHibernate;
    private AuthorRepository authors;
    private Statistics statistics;

    @BeforeEach
    void setUp() {
        jeHibernate = LibraryDatabase.start();
        authors = jeHibernate.repositories().get(AuthorRepository.class);
        statistics = LibraryDatabase.statistics(jeHibernate);
    }

    @AfterEach
    void tearDown() {
        jeHibernate.close();
    }

    /** 25 authors in two countries whose ratings repeat, so that sorting by rating alone is ambiguous. */
    private void seedAuthors() {
        List<Author> seed = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            seed.add(new Author("author-" + i, i % 2 == 0 ? "DE" : "US", i % 3).withBooks("one", "two"));
        }
        authors.createAll(seed);
        statistics.clear();
    }

    // --- Keyset pagination ---

    @Test
    void keysetPagesVisitEveryRowOnceInOrder() {
        seedAuthors();

        List<Long> visited = readAllPages(() -> authors.query().orderByDesc("rating"), 4);

        List<Long> expected = authors.query().orderByDesc("rating").orderByDesc("id").listValues("id", Long.class);
        assertThat(visited).hasSize(25).isEqualTo(expected);
    }

    @Test
    void keysetPagesSupportMixedDirectionsAndFilters() {
        seedAuthors();

        List<Long> visited = readAllPages(
            () -> authors.query().and("country", "DE").orderBy("rating").orderByDesc("name"), 5);

        List<Long> expected = authors.query().and("country", "DE")
            .orderBy("rating").orderByDesc("name").listValues("id", Long.class);
        assertThat(visited).hasSize(13).isEqualTo(expected);
    }

    @Test
    void keysetPagesWorkWithoutExplicitOrderAndWithTimestamps() {
        seedAuthors();

        assertThat(readAllPages(authors::query, 10)).hasSize(25).isSorted();
        assertThat(readAllPages(() -> authors.query().orderBy("createdAt"), 7)).hasSize(25).doesNotHaveDuplicates();
    }

    @Test
    void keysetPageCountsParentsNotJoinedRows() {
        seedAuthors();

        var page = authors.query().fetchLeft("books").orderBy("name").getPageAfter(null, 5);

        assertThat(page.content()).hasSize(5).doesNotHaveDuplicates()
            .allSatisfy(author -> assertThat(author.getBooks()).hasSize(2));
        assertThat(page.hasNext()).isTrue();
        assertThat(readAllPages(() -> authors.query().fetch("books").orderBy("name"), 5)).hasSize(25);
    }

    @Test
    void keysetPagesCanBeSortedByAnAssociatedEntity() {
        seedAuthors();

        List<Long> visited = jeHibernate.withReadOnly(session -> {
            List<Long> ids = new ArrayList<>();
            Keyset position = null;
            do {
                var page = session.query(Book.class).orderByDesc("author.name").getPageAfter(position, 7);
                page.content().forEach(book -> ids.add(book.getId()));
                position = page.next();
            } while (position != null);
            return ids;
        });

        assertThat(visited).hasSize(50).doesNotHaveDuplicates();
    }

    @Test
    void keysetPageEndsExactlyAtTheLastRow() {
        seedAuthors();

        var page = authors.query().getPageAfter(null, 25);

        assertThat(page.content()).hasSize(25);
        assertThat(page.hasNext()).isFalse();
    }

    @Test
    void keysetFromAnotherSortOrderIsRejected() {
        seedAuthors();
        Keyset position = authors.query().getPageAfter(null, 5).next();

        QueryBuilder<Author> differentlySorted = authors.query().orderBy("name");

        assertThatIllegalArgumentException().isThrownBy(() -> differentlySorted.getPageAfter(position, 5));
    }

    private List<Long> readAllPages(Supplier<QueryBuilder<Author>> query, int pageSize) {
        List<Long> ids = new ArrayList<>();
        Keyset position = null;
        do {
            var page = query.get().getPageAfter(position, pageSize);
            page.content().forEach(author -> ids.add(author.getId()));
            position = page.next();
        } while (position != null);
        return ids;
    }

    // --- Projections ---

    record AuthorSummary(Long id, String name, int rating, Instant createdAt) {
    }

    record BookTitle(String title, String authorName) {
    }

    @Test
    void projectionReadsRecordsWithoutLoadingEntities() {
        seedAuthors();

        List<AuthorSummary> top = authors.query().and("country", "US").orderByDesc("rating").orderBy("name").limit(3)
            .listAs(AuthorSummary.class, "id", "name", "rating", "createdAt");

        assertThat(top).extracting(AuthorSummary::name).containsExactly("author-11", "author-17", "author-23");
        assertThat(top).allSatisfy(summary -> assertThat(summary.createdAt()).isNotNull());
        assertThat(statistics.getEntityLoadCount()).isZero();
        assertThat(statistics.getPrepareStatementCount()).isOne();
    }

    @Test
    void projectionFollowsDottedPaths() {
        authors.create(new Author("Ende", "DE", 5).withBooks("Momo"));

        List<BookTitle> titles = jeHibernate.withReadOnly(session ->
            session.query(Book.class).listAs(BookTitle.class, "title", "author.name"));

        assertThat(titles).containsExactly(new BookTitle("Momo", "Ende"));
    }

    // --- Offset pagination ---

    @Test
    void lastPageNeedsNoCountQuery() {
        seedAuthors();

        var last = authors.query().getPage(2, 10);
        assertThat(last.content()).hasSize(5);
        assertThat(last.totalElements()).isEqualTo(25);
        assertThat(statistics.getPrepareStatementCount()).isOne();

        var first = authors.query().getPage(0, 10);
        assertThat(first.totalElements()).isEqualTo(25);
        var beyond = authors.query().getPage(9, 10);
        assertThat(beyond.content()).isEmpty();
        assertThat(beyond.totalElements()).isEqualTo(25);
    }

    @Test
    void innerFetchPagesAreFullAndMatchTheTotal() {
        for (int i = 0; i < 10; i++) {
            Author author = new Author("author-" + i, "DE", 1);
            authors.create(i % 2 == 0 ? author : author.withBooks("one", "two"));
        }

        var page = authors.query().fetch("books").orderBy("name").getPage(0, 3);

        assertThat(page.content()).extracting(Author::getName).containsExactly("author-1", "author-3", "author-5");
        assertThat(page.totalElements()).isEqualTo(5);
        assertThat(authors.query().fetch("books").count()).isEqualTo(5);
        assertThat(authors.query().fetch("books").list()).hasSize(5);
    }

    @Test
    void hugePageNumbersReturnAnEmptyPageInsteadOfOverflowing() {
        seedAuthors();

        assertThat(authors.query().getPage(Integer.MAX_VALUE, 100).content()).isEmpty();
        assertThat(authors.findAll(Integer.MAX_VALUE / 2, 100)).isEmpty();
    }

    // --- Other fixes ---

    @Test
    void firstDoesNotLimitLaterCallsOnTheSameBuilder() {
        seedAuthors();
        QueryBuilder<Author> query = authors.query().and("country", "US");

        assertThat(query.first()).isPresent();
        assertThat(query.list()).hasSize(12);
    }

    @Test
    void comparingWithNullMatchesNullColumns() {
        authors.create(new Author("nowhere", null, 1));
        authors.create(new Author("somewhere", "DE", 1));

        assertThat(authors.query().and("country", null).list()).extracting(Author::getName).containsExactly("nowhere");
        assertThat(authors.query().notEqual("country", null).list())
            .extracting(Author::getName).containsExactly("somewhere");
    }

    @Test
    void existsReadsAtMostOneRow() {
        seedAuthors();

        assertThat(authors.query().and("country", "DE").exists()).isTrue();
        assertThat(authors.query().and("country", "FR").exists()).isFalse();
    }

    @Test
    void fetchAcceptsNestedPaths() {
        authors.create(new Author("Ende", "DE", 5).withBooks("Momo"));
        statistics.clear();

        Author author = authors.query().fetchLeft("books").fetchLeft("books.author").first().orElseThrow();

        assertThat(author.getBooks().get(0).getAuthor().getName()).isEqualTo("Ende");
        assertThat(statistics.getPrepareStatementCount()).isOne();
    }

    @Test
    void sessionQueriesLeaveTheSessionOpenAndReturnManagedEntities() {
        seedAuthors();

        jeHibernate.withSessionVoid(session -> {
            Author author = session.query(Author.class).and("name", "author-3").first().orElseThrow();
            assertThat(session.query(Author.class).count()).isEqualTo(25);
            try (var stream = session.query(Author.class).stream()) {
                assertThat(stream).hasSize(25);
            }
            author.setName("renamed");
        });

        assertThat(authors.query().and("name", "renamed").exists()).isTrue();
    }

    @Test
    void sessionQueriesRefuseToRunOnAnotherThread() {
        jeHibernate.withSessionVoid(session -> {
            QueryBuilder<Author> query = session.query(Author.class);
            assertThatIllegalStateException().isThrownBy(query::listAsync);
        });
    }
}
