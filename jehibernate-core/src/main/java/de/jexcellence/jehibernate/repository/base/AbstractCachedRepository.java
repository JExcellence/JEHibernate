package de.jexcellence.jehibernate.repository.base;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.CacheLoader;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.LoadingCache;
import com.github.benmanes.caffeine.cache.stats.CacheStats;
import de.jexcellence.jehibernate.transaction.TransactionTemplate;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * Repository with an in-memory entity cache, looked up by ID or by a second, unique key such as a
 * player name, on top of {@link AbstractCrudRepository}.
 * <ul>
 *   <li><b>One copy per entity.</b> Entities are cached by ID; the key only maps to an ID. Both lookups
 *       therefore return the same state, and an entity whose key changed is no longer found under its
 *       old key.</li>
 *   <li><b>Reads</b> load missing entities from the database. Concurrent misses for the same ID or key
 *       share one query.</li>
 *   <li><b>Writes</b> go to the database first and then update the cache. If a write fails, the entity
 *       is evicted, so that a retry (e.g. after an optimistic lock conflict) reads the current row.</li>
 *   <li><b>Stale-while-revalidate</b> (optional): with {@code refreshAfterWrite}, an old entry is still
 *       served while it is reloaded in the background.</li>
 *   <li><b>Multi-tenancy:</b> entries are kept per tenant.</li>
 * </ul>
 * <p>
 * The cache does not see changes made elsewhere, i.e. by other servers, by plain SQL or in
 * {@code withSession}. Such changes become visible when the entry expires (30 minutes by default) or
 * is evicted. Cached instances are shared between callers; do not modify one without saving it.
 *
 * @param <T>  the entity type
 * @param <I>  the ID type
 * @param <K>  the cache key type
 * @since 1.0
 */
public abstract class AbstractCachedRepository<T, I, K> extends AbstractCrudRepository<T, I> {

    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractCachedRepository.class);

    private final LoadingCache<TenantKey<I>, CachedEntity<T, K>> entities;
    private final Cache<TenantKey<K>, I> idsByKey;
    private final Function<T, K> keyExtractor;

    /** {@code tenant} is {@code null} without multi-tenancy. */
    private record TenantKey<V>(Object tenant, V value) {
    }

    /**
     * {@code keys} are the keys this state may be looked up by: the extracted one and the one it was
     * queried with, which can differ under a case-insensitive collation. Every write replaces the
     * whole record, which is what invalidates outdated keys.
     */
    private record CachedEntity<E, Q>(E entity, Set<Q> keys) {
    }

    /**
     * Cache configuration record.
     *
     * @param expiration        base TTL for cache entries
     * @param maxSize           maximum number of entries per cache layer
     * @param expireAfterAccess if true, TTL resets on each access; if false, TTL is from write time
     * @param refreshAfterWrite if non-null, enables stale-while-revalidate: expired entries serve
     *                          stale data immediately while reloading in the background
     * @param jitterPercent     how far the TTL of each entry randomly deviates from {@code expiration}
     *                          (0-50, default 10), so that preloaded entries do not all expire at once
     */
    public record CacheConfig(
        Duration expiration,
        int maxSize,
        boolean expireAfterAccess,
        Duration refreshAfterWrite,
        int jitterPercent
    ) {
        public CacheConfig {
            if (expiration == null) expiration = Duration.ofMinutes(30);
            if (maxSize <= 0) maxSize = 10_000;
            if (jitterPercent < 0 || jitterPercent > 50) jitterPercent = 10;
        }

        public static Builder builder() { return new Builder(); }

        public static final class Builder {
            private Duration expiration = Duration.ofMinutes(30);
            private int maxSize = 10_000;
            private boolean expireAfterAccess = false;
            private Duration refreshAfterWrite = null;
            private int jitterPercent = 10;

            public Builder expiration(Duration expiration) { this.expiration = expiration; return this; }
            public Builder maxSize(int maxSize) { this.maxSize = maxSize; return this; }
            public Builder expireAfterAccess(boolean expireAfterAccess) { this.expireAfterAccess = expireAfterAccess; return this; }
            /**
             * Enables stale-while-revalidate: after this duration, the next access returns the
             * stale value immediately and triggers an async reload. Set to ~80% of expiration
             * for best results. Users never block on revalidation.
             */
            public Builder refreshAfterWrite(Duration refresh) { this.refreshAfterWrite = refresh; return this; }
            /** Percentage of TTL added as random jitter (0-50, default 10). */
            public Builder jitterPercent(int jitterPercent) { this.jitterPercent = jitterPercent; return this; }
            public CacheConfig build() { return new CacheConfig(expiration, maxSize, expireAfterAccess, refreshAfterWrite, jitterPercent); }
        }
    }

    // --- Constructors ---

    protected AbstractCachedRepository(
        ExecutorService executorService,
        EntityManagerFactory entityManagerFactory,
        Class<T> entityClass,
        Function<T, K> keyExtractor
    ) {
        this(executorService, entityManagerFactory, entityClass, keyExtractor,
            CacheConfig.builder().build());
    }

    protected AbstractCachedRepository(
        ExecutorService executorService,
        EntityManagerFactory entityManagerFactory,
        Class<T> entityClass,
        Function<T, K> keyExtractor,
        CacheConfig config
    ) {
        super(executorService, entityManagerFactory, entityClass);
        this.keyExtractor = keyExtractor;
        this.entities = buildEntityCache(config);
        this.idsByKey = this.<TenantKey<K>, I>cacheBuilder(config).build();
        logCacheInit(config);
    }

    /**
     * Cached-repository constructor that infers the entity class from the generic type argument, so
     * subclasses need not pass {@code Class<T>}:
     * <pre>{@code
     * public class PlayerRepository extends AbstractCachedRepository<PlayerData, UUID, UUID> {
     *     public PlayerRepository(ExecutorService ex, EntityManagerFactory emf) {
     *         super(ex, emf, PlayerData::getId);   // PlayerData resolved by reflection
     *     }
     * }
     * }</pre>
     *
     * @param executorService the executor service for async operations
     * @param entityManagerFactory the JPA entity manager factory
     * @param keyExtractor extracts the cache key from an entity
     */
    protected AbstractCachedRepository(
        ExecutorService executorService,
        EntityManagerFactory entityManagerFactory,
        Function<T, K> keyExtractor
    ) {
        this(executorService, entityManagerFactory, keyExtractor, CacheConfig.builder().build());
    }

    /**
     * As {@link #AbstractCachedRepository(ExecutorService, EntityManagerFactory, Function)} but with an
     * explicit cache configuration. The entity class is inferred from the generic type argument.
     *
     * @param executorService the executor service for async operations
     * @param entityManagerFactory the JPA entity manager factory
     * @param keyExtractor extracts the cache key from an entity
     * @param config the cache configuration
     */
    protected AbstractCachedRepository(
        ExecutorService executorService,
        EntityManagerFactory entityManagerFactory,
        Function<T, K> keyExtractor,
        CacheConfig config
    ) {
        super(executorService, entityManagerFactory);   // entity class resolved by reflection
        this.keyExtractor = keyExtractor;
        this.entities = buildEntityCache(config);
        this.idsByKey = this.<TenantKey<K>, I>cacheBuilder(config).build();
        logCacheInit(config);
    }

    private void logCacheInit(CacheConfig config) {
        LOGGER.info("Cache initialized for {} — maxSize={}, expiration={} (jitter={}%), strategy={}, refresh={}",
            this.entityClass.getSimpleName(), config.maxSize(), config.expiration(), config.jitterPercent(),
            config.expireAfterAccess() ? "expireAfterAccess" : "expireAfterWrite",
            config.refreshAfterWrite() != null ? config.refreshAfterWrite() : "disabled");
    }

    private LoadingCache<TenantKey<I>, CachedEntity<T, K>> buildEntityCache(CacheConfig config) {
        Caffeine<TenantKey<I>, CachedEntity<T, K>> builder = cacheBuilder(config);
        if (config.refreshAfterWrite() != null) {
            builder.refreshAfterWrite(config.refreshAfterWrite());
        }
        return builder.build(new CacheLoader<>() {
            @Override
            public CachedEntity<T, K> load(TenantKey<I> key) {
                throw new UnsupportedOperationException("Entities are loaded by findById and findByKey");
            }

            @Override
            public CompletableFuture<CachedEntity<T, K>> asyncReload(
                TenantKey<I> key, CachedEntity<T, K> oldValue, Executor executor) {
                return reloadInBackground(key, executor);
            }
        });
    }

    @SuppressWarnings("unchecked")
    private <C, V> Caffeine<C, V> cacheBuilder(CacheConfig config) {
        long ttlNanos = config.expiration().toNanos();
        long jitterNanos = ttlNanos / 100 * config.jitterPercent();
        BiFunction<C, V, Duration> ttl = (key, value) -> Duration.ofNanos(
            ttlNanos + ThreadLocalRandom.current().nextLong(-jitterNanos, jitterNanos + 1));

        return (Caffeine<C, V>) Caffeine.newBuilder()
            .maximumSize(config.maxSize())
            .executor(executorService)
            .expireAfter((Expiry<Object, Object>) (Expiry<?, ?>)
                (config.expireAfterAccess() ? Expiry.accessing(ttl) : Expiry.writing(ttl)))
            .recordStats();
    }

    /**
     * Reloads an entity in the background. Called on the thread that read the entry: opening the
     * session here binds it to that caller's tenant, which the executor thread would not know.
     */
    private CompletableFuture<CachedEntity<T, K>> reloadInBackground(TenantKey<I> key, Executor executor) {
        EntityManager em = entityManagerFactory.createEntityManager();
        try {
            return CompletableFuture.supplyAsync(() -> {
                try (em) {
                    TransactionTemplate.markReadOnly(em);
                    T current = TransactionTemplate.inTransaction(em, open -> open.find(entityClass, key.value()));
                    if (current == null) {
                        return null;
                    }
                    indexKey(key.tenant(), current, key.value());
                    return cached(current);
                }
            }, executor);
        } catch (RejectedExecutionException e) {
            em.close();
            throw e;
        }
    }

    // --- Overridden CRUD methods with cache maintenance ---

    @Override
    public Optional<T> findById(I id) {
        TenantKey<I> cacheKey = tenantKey(id);
        boolean[] loaded = new boolean[1];
        CachedEntity<T, K> hit = entities.get(cacheKey, key -> {
            loaded[0] = true;
            return super.findById(id).map(this::cached).orElse(null);
        });
        if (hit == null) {
            return Optional.empty();
        }
        if (loaded[0]) {
            indexKey(cacheKey.tenant(), hit.entity(), id);
        }
        return Optional.of(hit.entity());
    }

    @Override
    public T create(T entity) {
        return writeThrough(entity, super::create);
    }

    @Override
    public List<T> createAll(Collection<T> newEntities) {
        return writeAllThrough(newEntities, super::createAll);
    }

    @Override
    public T update(T entity) {
        return writeThrough(entity, super::update);
    }

    @Override
    public List<T> updateAll(Collection<T> changedEntities) {
        return writeAllThrough(changedEntities, super::updateAll);
    }

    @Override
    public T save(T entity) {
        return writeThrough(entity, super::save);
    }

    @Override
    public List<T> saveAll(Collection<T> changedEntities) {
        return writeAllThrough(changedEntities, super::saveAll);
    }

    @Override
    public T refresh(T entity) {
        return writeThrough(entity, super::refresh);
    }

    // Deletes evict afterwards: evicting first would let a concurrent read put the row back into the
    // cache before the delete commits.

    @Override
    public void delete(I id) {
        try {
            super.delete(id);
        } finally {
            evictById(id);
        }
    }

    @Override
    public void deleteEntity(T entity) {
        try {
            super.deleteEntity(entity);
        } finally {
            evict(entity);
        }
    }

    @Override
    public void deleteAll(Collection<I> ids) {
        try {
            super.deleteAll(ids);
        } finally {
            ids.forEach(this::evictById);
        }
    }

    // --- Cache-specific query methods ---

    /**
     * Find an entity by its cache key (memory-only lookup, no DB fallback).
     */
    public Optional<T> findByKey(K key) {
        I id = idsByKey.getIfPresent(tenantKey(key));
        return id == null ? Optional.empty() : cachedUnderKey(id, key);
    }

    /**
     * Find an entity by its cache key with DB fallback. Concurrent misses for the same key share one
     * query.
     *
     * @param queryAttribute the entity attribute holding the key
     * @param key            the key
     */
    public Optional<T> findByKey(String queryAttribute, K key) {
        TenantKey<K> cacheKey = tenantKey(key);
        I id = idsByKey.get(cacheKey, k -> loadByKey(queryAttribute, k));
        if (id == null) {
            return Optional.empty();
        }
        Optional<T> cached = cachedUnderKey(id, key);
        if (cached.isPresent()) {
            return cached;
        }
        // The entity was evicted or rewritten since the key was indexed: ask the database.
        idsByKey.asMap().remove(cacheKey, id);
        id = idsByKey.get(cacheKey, k -> loadByKey(queryAttribute, k));
        return id == null ? Optional.empty() : findById(id);
    }

    /**
     * Runs inside {@code idsByKey}'s loader and writes to {@code entities}. The reverse nesting must not
     * exist anywhere in this class, or two threads could wait for each other's cache entry.
     */
    private I loadByKey(String queryAttribute, TenantKey<K> cacheKey) {
        T entity = query().and(queryAttribute, cacheKey.value()).first().orElse(null);
        if (entity == null) {
            return null;
        }
        I id = idOf(entity);
        K extracted = keyExtractor.apply(entity);
        Set<K> keys = extracted == null || extracted.equals(cacheKey.value())
            ? Set.of(cacheKey.value())
            : Set.of(cacheKey.value(), extracted);
        entities.put(new TenantKey<>(cacheKey.tenant(), id), new CachedEntity<>(entity, keys));
        return id;
    }

    private Optional<T> cachedUnderKey(I id, K key) {
        return Optional.ofNullable(entities.getIfPresent(tenantKey(id)))
            .filter(hit -> hit.keys().contains(key))
            .map(CachedEntity::entity);
    }

    public CompletableFuture<Optional<T>> findByKeyAsync(String queryAttribute, K key) {
        return CompletableFuture.supplyAsync(() -> findByKey(queryAttribute, key), executorService);
    }

    /**
     * Get an entity by key, creating it if not found in cache or DB.
     */
    public T getOrCreate(String queryAttribute, K key, Function<K, T> creator) {
        return findByKey(queryAttribute, key).orElseGet(() -> create(creator.apply(key)));
    }

    public CompletableFuture<T> getOrCreateAsync(String queryAttribute, K key, Function<K, T> creator) {
        return CompletableFuture.supplyAsync(() -> getOrCreate(queryAttribute, key, creator), executorService);
    }

    // --- Eviction ---

    public void evict(T entity) {
        K key = keyExtractor.apply(entity);
        if (key != null) {
            idsByKey.invalidate(tenantKey(key));
        }
        I id = idOf(entity);
        if (id != null) {
            evictById(id);
        }
    }

    public void evictById(I id) {
        TenantKey<I> cacheKey = tenantKey(id);
        CachedEntity<T, K> removed = entities.asMap().remove(cacheKey);
        if (removed != null) {
            removed.keys().forEach(key -> idsByKey.invalidate(tenantKey(key)));
        }
    }

    public void evictByKey(K key) {
        I id = idsByKey.asMap().remove(tenantKey(key));
        if (id != null) {
            entities.invalidate(tenantKey(id));
        }
    }

    /**
     * Clears the cache, for all tenants.
     */
    public void evictAll() {
        idsByKey.invalidateAll();
        entities.invalidateAll();
        LOGGER.debug("All caches cleared for {}", getEntityClass().getSimpleName());
    }

    // --- Preloading ---

    /**
     * Preloads all entities into the cache.
     * <b>Warning:</b> Use {@link #preload(int)} with a limit for large datasets.
     */
    public void preload() {
        List<T> all = findAll();
        all.forEach(this::cacheEntity);
        LOGGER.info("Preloaded {} entities into cache for {}", all.size(), getEntityClass().getSimpleName());
    }

    /**
     * Preloads up to {@code limit} entities into the cache.
     * Safer than {@link #preload()} for large tables.
     *
     * @param limit maximum number of entities to preload
     */
    public void preload(int limit) {
        List<T> page = findAll(0, limit);
        page.forEach(this::cacheEntity);
        LOGGER.info("Preloaded {} entities (limit={}) into cache for {}",
            page.size(), limit, getEntityClass().getSimpleName());
    }

    public CompletableFuture<Void> preloadAsync() {
        return CompletableFuture.runAsync(this::preload, executorService);
    }

    public CompletableFuture<Void> preloadAsync(int limit) {
        return CompletableFuture.runAsync(() -> preload(limit), executorService);
    }

    // --- Cache inspection & monitoring ---

    /**
     * @return the current tenant's cached entities by key
     */
    public Map<K, T> getCachedByKey() {
        Map<K, T> byKey = new HashMap<>();
        getCachedById().values().forEach(entity -> {
            K key = keyExtractor.apply(entity);
            if (key != null) {
                byKey.put(key, entity);
            }
        });
        return Collections.unmodifiableMap(byKey);
    }

    /**
     * @return the current tenant's cached entities by ID
     */
    public Map<I, T> getCachedById() {
        Object tenant = currentTenant();
        Map<I, T> byId = new HashMap<>();
        entities.asMap().forEach((key, hit) -> {
            if (Objects.equals(tenant, key.tenant())) {
                byId.put(key.value(), hit.entity());
            }
        });
        return Collections.unmodifiableMap(byId);
    }

    /**
     * @return the approximate number of cached keys, across all tenants
     */
    public long getCacheSize() {
        return idsByKey.estimatedSize();
    }

    /**
     * @return the approximate number of cached entities, across all tenants
     */
    public long getIdCacheSize() {
        return entities.estimatedSize();
    }

    public CacheStats getKeyCacheStats() {
        return idsByKey.stats();
    }

    public CacheStats getIdCacheStats() {
        return entities.stats();
    }

    /**
     * Logs current cache statistics at INFO level.
     * Call periodically or on-demand to monitor cache health.
     * <p>
     * Logs: hit rate, hit/miss counts, eviction count, and cache size.
     */
    public void logCacheStats() {
        CacheStats keyStats = idsByKey.stats();
        CacheStats idStats = entities.stats();
        LOGGER.info("Cache stats for {} — " +
                "keyCache: hitRate={}, hits={}, misses={}, evictions={}, size={} | " +
                "idCache: hitRate={}, hits={}, misses={}, evictions={}, size={}",
            getEntityClass().getSimpleName(),
            String.format("%.1f%%", keyStats.hitRate() * 100),
            keyStats.hitCount(), keyStats.missCount(), keyStats.evictionCount(),
            idsByKey.estimatedSize(),
            String.format("%.1f%%", idStats.hitRate() * 100),
            idStats.hitCount(), idStats.missCount(), idStats.evictionCount(),
            entities.estimatedSize());
    }

    // --- Internal ---

    private T writeThrough(T entity, UnaryOperator<T> write) {
        try {
            T written = write.apply(entity);
            cacheEntity(written);
            return written;
        } catch (RuntimeException e) {
            evict(entity);
            throw e;
        }
    }

    private List<T> writeAllThrough(Collection<T> written, Function<Collection<T>, List<T>> write) {
        try {
            List<T> result = write.apply(written);
            result.forEach(this::cacheEntity);
            return result;
        } catch (RuntimeException e) {
            written.forEach(this::evict);
            throw e;
        }
    }

    private void cacheEntity(T entity) {
        I id = idOf(entity);
        if (id != null) {
            TenantKey<I> cacheKey = tenantKey(id);
            entities.put(cacheKey, cached(entity));
            indexKey(cacheKey.tenant(), entity, id);
        }
    }

    private CachedEntity<T, K> cached(T entity) {
        K key = keyExtractor.apply(entity);
        return new CachedEntity<>(entity, key == null ? Set.of() : Set.of(key));
    }

    private void indexKey(Object tenant, T entity, I id) {
        K key = keyExtractor.apply(entity);
        if (key != null) {
            idsByKey.put(new TenantKey<>(tenant, key), id);
        }
    }

    @SuppressWarnings("unchecked")
    private I idOf(T entity) {
        return (I) identifierOf(entity);
    }

    private <V> TenantKey<V> tenantKey(V value) {
        return new TenantKey<>(currentTenant(), value);
    }

    private Object currentTenant() {
        var resolver = entityManagerFactory.unwrap(SessionFactoryImplementor.class).getCurrentTenantIdentifierResolver();
        return resolver == null ? null : resolver.resolveCurrentTenantIdentifier();
    }
}
