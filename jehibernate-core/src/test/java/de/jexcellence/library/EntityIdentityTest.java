package de.jexcellence.library;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class EntityIdentityTest {

    @Test
    void equalIdsOfDifferentEntityTypesAreNotEqual() {
        Author author = new Author("a", "DE", 1);
        author.setId(1L);
        Book book = new Book("b", author);
        book.setId(1L);

        assertThat(author.equals(book)).isFalse();
    }

    @Test
    void entityEqualsItsLazyProxy() {
        try (var jeHibernate = LibraryDatabase.start()) {
            var authors = jeHibernate.repositories().get(AuthorRepository.class);
            Author author = authors.create(new Author("a", "DE", 1));

            jeHibernate.withSessionVoid(session -> {
                Author proxy = session.getEntityManager().getReference(Author.class, author.getId());
                assertThat(author.equals(proxy)).isTrue();
                assertThat(proxy.equals(author)).isTrue();
                assertThat(proxy.hashCode()).isEqualTo(author.hashCode());
            });
        }
    }

    @Test
    void deserializedNewEntityHasAWorkingHashCode() throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(new Shelf(null, "north"));
        }
        try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            Object copy = in.readObject();
            assertThat(Set.of(copy)).contains(copy);
        }
    }

    @Test
    void createdAtIsGeneratedUnlessSupplied() {
        try (var jeHibernate = LibraryDatabase.start()) {
            var authors = jeHibernate.repositories().get(AuthorRepository.class);
            Instant original = Instant.parse("2020-01-01T00:00:00Z");
            Author imported = new Author("imported", "DE", 1);
            imported.setCreatedAt(original);

            Long importedId = authors.create(imported).getId();
            Long newId = authors.create(new Author("new", "DE", 1)).getId();

            assertThat(authors.findByIdOrThrow(importedId).getCreatedAt()).isEqualTo(original);
            assertThat(authors.findByIdOrThrow(newId).getCreatedAt()).isAfter(original);
        }
    }
}
