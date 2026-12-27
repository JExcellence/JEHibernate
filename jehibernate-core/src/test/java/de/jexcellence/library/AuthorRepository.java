package de.jexcellence.library;

import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

public class AuthorRepository extends AbstractCrudRepository<Author, Long> {
    public AuthorRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
