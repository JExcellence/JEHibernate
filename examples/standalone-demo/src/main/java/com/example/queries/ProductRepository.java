package com.example.queries;

import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

public class ProductRepository extends AbstractCrudRepository<Product, Long> {

    public ProductRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
