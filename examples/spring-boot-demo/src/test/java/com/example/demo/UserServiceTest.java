package com.example.demo;

import de.jexcellence.jehibernate.exception.TransactionException;
import de.jexcellence.jehibernate.spring.test.JEHibernateRepositoryTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Creates the schema with the real migration, so a missing column fails here and not in production. */
@JEHibernateRepositoryTest(scanPackages = "com.example.demo", ddlAuto = "validate", migrationEnabled = true)
class UserServiceTest {

    @Autowired
    private UserService users;
    @Autowired
    private UserRepository repository;

    @AfterEach
    void deleteUsers() {
        repository.deleteAll(repository.query().listValues("id", Long.class));
    }

    @Test
    void searchesEmailAndName() {
        users.register("alice@example.com", "Alice");
        users.register("bob@example.com", "Bob");
        users.register("carol@bobsleigh.test", "Carol");

        assertThat(users.search("ob")).extracting(UserService.UserSummary::displayName)
            .containsExactly("Bob", "Carol");
    }

    @Test
    void deactivatedUsersAreNotListed() {
        users.register("alice@example.com", "Alice");
        User bob = users.register("bob@example.com", "Bob");
        users.deactivate(bob.getId());

        assertThat(users.activeUsers(0, 10).content()).extracting(User::getDisplayName).containsExactly("Alice");
    }

    @Test
    void rejectsADuplicateEmail() {
        users.register("alice@example.com", "Alice");

        assertThatThrownBy(() -> users.register("alice@example.com", "Impostor"))
            .isInstanceOf(TransactionException.class);
    }
}
