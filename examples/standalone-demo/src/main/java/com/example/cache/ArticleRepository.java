package com.example.cache;

import de.jexcellence.jehibernate.repository.base.AbstractCachedRepository;
import jakarta.persistence.EntityManagerFactory;

import java.time.Duration;
import java.util.concurrent.ExecutorService;

/** Keeps articles in memory and finds them by ID or slug. */
public class ArticleRepository extends AbstractCachedRepository<Article, Long, String> {

    public ArticleRepository(ExecutorService executor, EntityManagerFactory emf) {
        super(executor, emf, Article::getSlug, CacheConfig.builder()
            .maxSize(1_000)
            .expiration(Duration.ofMinutes(30))
            .refreshAfterWrite(Duration.ofMinutes(25))
            .build());
    }
}
