package com.example.tenancy;

import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

public class NoteRepository extends AbstractCrudRepository<Note, Long> {

    public NoteRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
