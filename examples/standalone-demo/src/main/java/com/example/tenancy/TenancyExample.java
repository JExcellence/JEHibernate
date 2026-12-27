package com.example.tenancy;

import com.example.ExampleDatabase;
import de.jexcellence.jehibernate.tenant.MultiTenancyConfig;
import de.jexcellence.jehibernate.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Several customers in one table, each seeing only their own rows. */
public class TenancyExample {

    private static final Logger LOGGER = LoggerFactory.getLogger(TenancyExample.class);

    public static void main(String[] args) {
        try (var jeHibernate = ExampleDatabase.open(TenancyExample.class,
            config -> config.multiTenancy(MultiTenancyConfig.discriminator()))) {

            var notes = jeHibernate.repositories().get(NoteRepository.class);

            try (var ignored = TenantContext.open("acme")) {
                notes.create(new Note("Call the supplier"));
                notes.create(new Note("Send the invoice"));
            }
            try (var ignored = TenantContext.open("globex")) {
                notes.create(new Note("Book a room"));
                LOGGER.info("Globex sees {} note", notes.count());
            }

            countOnOtherThreads(notes);

            try {
                notes.count();
            } catch (IllegalStateException e) {
                LOGGER.info("Without a tenant the query is refused: {}", e.getMessage());
            }
        }
    }

    private static void countOnOtherThreads(NoteRepository notes) {
        // Your own executor only knows the tenant if you wrap it.
        ExecutorService executor = TenantContext.propagating(Executors.newFixedThreadPool(2));
        try (var ignored = TenantContext.open("acme")) {
            // The *Async methods run as the tenant bound here.
            LOGGER.info("Acme sees {} notes (query().countAsync)", notes.query().countAsync().join());
            LOGGER.info("Acme sees {} notes (own executor)",
                CompletableFuture.supplyAsync(notes::count, executor).join());
        } finally {
            executor.shutdown();
        }
    }
}
