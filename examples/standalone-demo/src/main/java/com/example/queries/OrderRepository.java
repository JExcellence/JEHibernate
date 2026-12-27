package com.example.queries;

import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

public class OrderRepository extends AbstractCrudRepository<Order, Long> {

    public OrderRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
