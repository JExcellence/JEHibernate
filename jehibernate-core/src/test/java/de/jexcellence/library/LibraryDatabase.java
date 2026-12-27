package de.jexcellence.library;

import de.jexcellence.jehibernate.config.ConfigurationBuilder;
import de.jexcellence.jehibernate.config.DatabaseType;
import de.jexcellence.jehibernate.core.JEHibernate;
import de.jexcellence.jehibernate.migration.MigrationConfig;
import de.jexcellence.jehibernate.migration.MigrationTool;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;

import java.util.UUID;
import java.util.function.Consumer;

/** Boots a throwaway H2 database holding the {@code library} entities, with statistics enabled. */
public final class LibraryDatabase {

    private LibraryDatabase() {
    }

    public static JEHibernate start() {
        return start(config -> { });
    }

    public static JEHibernate start(Consumer<ConfigurationBuilder> customizer) {
        return JEHibernate.builder()
            .configuration(config -> {
                config.database(DatabaseType.H2)
                    .url("jdbc:h2:mem:library-" + UUID.randomUUID())
                    .credentials("sa", "")
                    .ddlAuto("create-drop")
                    .migration(new MigrationConfig(false, MigrationTool.NONE, "classpath:db/migration"))
                    .property("hibernate.generate_statistics", true);
                customizer.accept(config);
            })
            .scanPackages("de.jexcellence.library")
            .build();
    }

    public static Statistics statistics(JEHibernate jeHibernate) {
        return jeHibernate.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
    }
}
