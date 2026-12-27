package com.example.audit;

import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

public class AccountRepository extends AbstractCrudRepository<Account, Long> {

    public AccountRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
