package com.example.queries;

import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

public class CustomerRepository extends AbstractCrudRepository<Customer, Long> {

    public CustomerRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
