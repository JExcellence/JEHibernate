package com.example.quickstart;

import de.jexcellence.jehibernate.config.DatabaseType;
import de.jexcellence.jehibernate.core.JEHibernate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

/** Connect, then create, read, update and delete, blocking and async. */
public class QuickStart {

    private static final Logger LOGGER = LoggerFactory.getLogger(QuickStart.class);

    public static void main(String[] args) {
        try (var jeHibernate = JEHibernate.builder()
            .configuration(config -> config
                .database(DatabaseType.H2)
                .url("jdbc:h2:mem:quickstart")
                .credentials("sa", "")
                .ddlAuto("create-drop"))
            .scanPackages("com.example.quickstart")
            .build()) {

            var users = jeHibernate.repositories().get(UserRepository.class);

            User alice = users.create(new User("alice"));
            LOGGER.info("Created {} with ID {}", alice.getUsername(), alice.getId());

            alice.deactivate();
            users.save(alice);
            LOGGER.info("Alice active: {}", users.findByIdOrThrow(alice.getId()).isActive());

            users.createAll(List.of(new User("bob"), new User("carol")));
            List<User> active = users.query().and("active", true).orderBy("username").list();
            LOGGER.info("Active users: {}", active.stream().map(User::getUsername).toList());

            // join() only keeps this program from ending early. Do not call it on a server's main thread.
            users.createAsync(new User("dave"))
                .thenCompose(dave -> users.findByIdAsync(dave.getId()))
                .thenAccept(found -> found.ifPresent(dave -> LOGGER.info("Loaded {}", dave.getUsername())))
                .join();

            users.delete(alice.getId());
            LOGGER.info("Users left: {}", users.count());
        }
    }
}
