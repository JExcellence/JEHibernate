package de.jexcellence.library;

import de.jexcellence.jehibernate.core.JEHibernate;
import de.jexcellence.jehibernate.exception.EntityNotFoundException;
import de.jexcellence.jehibernate.exception.OptimisticLockRetryException;
import de.jexcellence.jehibernate.transaction.OptimisticLockRetry;
import jakarta.persistence.OptimisticLockException;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

class LifecycleTest {

    @Test
    void closeWaitsForAsyncWritesInProgress() {
        JEHibernate jeHibernate = LibraryDatabase.start();
        AuthorRepository authors = jeHibernate.repositories().get(AuthorRepository.class);
        List<CompletableFuture<Author>> writes = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            writes.add(authors.createAsync(new Author("author-" + i, "DE", i)));
        }

        jeHibernate.close();

        assertThat(writes).allSatisfy(write -> assertThat(write).isCompleted());
    }

    @Test
    void errorsRollBackTheTransaction() {
        try (JEHibernate jeHibernate = LibraryDatabase.start()) {
            Statistics statistics = LibraryDatabase.statistics(jeHibernate);

            assertThatExceptionOfType(StackOverflowError.class).isThrownBy(() -> jeHibernate.withSessionVoid(session -> {
                session.persist(new Genre("sf", "Sci-Fi"));
                session.flush();
                throw new StackOverflowError();
            }));

            assertThat(statistics.getTransactionCount() - statistics.getSuccessfulTransactionCount()).isOne();
        }
    }

    @Test
    void libraryExceptionsKeepTheirTypeInsideASession() {
        try (JEHibernate jeHibernate = LibraryDatabase.start()) {
            AuthorRepository authors = jeHibernate.repositories().get(AuthorRepository.class);

            assertThatExceptionOfType(EntityNotFoundException.class)
                .isThrownBy(() -> jeHibernate.withSession(session -> authors.findByIdOrThrow(99L)));
        }
    }

    @Test
    void retriesAsOftenAsConfigured() {
        AtomicInteger attempts = new AtomicInteger();

        assertThatExceptionOfType(OptimisticLockRetryException.class)
            .isThrownBy(() -> OptimisticLockRetry.execute(() -> {
                attempts.incrementAndGet();
                throw new OptimisticLockException();
            }, 3, Duration.ofMillis(1)))
            .withMessageContaining("3 retries");

        assertThat(attempts).as("one attempt plus three retries").hasValue(4);
    }
}
