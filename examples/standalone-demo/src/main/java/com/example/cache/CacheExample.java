package com.example.cache;

import com.example.ExampleDatabase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A repository that answers repeated lookups from memory. */
public class CacheExample {

    private static final Logger LOGGER = LoggerFactory.getLogger(CacheExample.class);
    private static final String SLUG = "slug";

    public static void main(String[] args) {
        try (var jeHibernate = ExampleDatabase.open(CacheExample.class)) {
            var articles = jeHibernate.repositories().get(ArticleRepository.class);
            articles.create(new Article("hello", "Hello World"));
            articles.evictAll();

            // With the field name a miss falls back to the database, without it only memory is searched.
            LOGGER.info("In memory after evictAll: {}", articles.findByKey("hello").isPresent());
            LOGGER.info("From the database: {}", articles.findByKey(SLUG, "hello").map(Article::getTitle).orElseThrow());
            LOGGER.info("In memory now: {}", articles.findByKey("hello").isPresent());

            // Cached entities are shared between callers: save every change, so all of them see the same state.
            Article article = articles.findByKey(SLUG, "hello").orElseThrow();
            article.setSlug("welcome");
            articles.save(article);
            LOGGER.info("Old slug found: {}, new slug found: {}",
                articles.findByKey(SLUG, "hello").isPresent(), articles.findByKey(SLUG, "welcome").isPresent());

            articles.logCacheStats();
        }
    }
}
