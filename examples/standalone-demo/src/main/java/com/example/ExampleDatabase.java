package com.example;

import de.jexcellence.jehibernate.config.ConfigurationBuilder;
import de.jexcellence.jehibernate.config.DatabaseType;
import de.jexcellence.jehibernate.core.JEHibernate;

import java.util.function.Consumer;

/** Opens an in-memory H2 database with the entities and repositories from an example's package. */
public final class ExampleDatabase {

    private ExampleDatabase() {
    }

    public static JEHibernate open(Class<?> example) {
        return open(example, config -> { });
    }

    public static JEHibernate open(Class<?> example, Consumer<ConfigurationBuilder> extraConfiguration) {
        return JEHibernate.builder()
            .configuration(config -> config
                .database(DatabaseType.H2)
                .url("jdbc:h2:mem:" + example.getSimpleName())
                .credentials("sa", "")
                .ddlAuto("create-drop"))
            .configuration(extraConfiguration)
            .scanPackages(example.getPackageName())
            .build();
    }
}
