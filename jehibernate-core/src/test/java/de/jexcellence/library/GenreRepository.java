package de.jexcellence.library;

import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

public class GenreRepository extends AbstractCrudRepository<Genre, String> {
    public GenreRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
