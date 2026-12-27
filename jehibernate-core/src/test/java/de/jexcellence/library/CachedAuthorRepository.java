package de.jexcellence.library;

import de.jexcellence.jehibernate.repository.base.AbstractCachedRepository;
import jakarta.persistence.EntityManagerFactory;

import java.util.concurrent.ExecutorService;

public class CachedAuthorRepository extends AbstractCachedRepository<Author, Long, String> {
    public CachedAuthorRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf, Author::getName);
    }

    public CachedAuthorRepository(ExecutorService executor, EntityManagerFactory emf, CacheConfig config) {
        super(executor, emf, Author::getName, config);
    }
}
