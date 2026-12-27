package com.example.plugin;

import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.UUID;
import java.util.concurrent.ExecutorService;

/** Not cached: another server may change a balance at any time. */
public class PlayerAccountRepository extends AbstractCrudRepository<PlayerAccount, UUID> {

    public PlayerAccountRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
