package com.example.quickstart;

import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

public class UserRepository extends AbstractCrudRepository<User, Long> {

    public UserRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
