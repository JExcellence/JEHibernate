package de.jexcellence.library;

import de.jexcellence.jehibernate.repository.base.AbstractCrudRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

public class ShelfRepository extends AbstractCrudRepository<Shelf, String> {
    public ShelfRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf);
    }
}
