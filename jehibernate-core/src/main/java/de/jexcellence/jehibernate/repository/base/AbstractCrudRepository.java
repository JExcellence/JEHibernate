package de.jexcellence.jehibernate.repository.base;

import de.jexcellence.jehibernate.entity.base.Identifiable;
import de.jexcellence.jehibernate.exception.EntityNotFoundException;
import de.jexcellence.jehibernate.exception.RepositoryException;
import de.jexcellence.jehibernate.exception.TransactionException;
import de.jexcellence.jehibernate.exception.ValidationException;
import de.jexcellence.jehibernate.logging.QueryLogger;
import de.jexcellence.jehibernate.repository.query.QueryBuilder;
import de.jexcellence.jehibernate.repository.query.Specification;
import de.jexcellence.jehibernate.session.SessionContext;
import de.jexcellence.jehibernate.transaction.TransactionTemplate;
import jakarta.persistence.CacheRetrieveMode;
import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Subgraph;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Root;
import org.hibernate.BatchSize;
import org.hibernate.Session;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Abstract base implementation of a CRUD repository with full async support and query capabilities.
 * <p>
 * This class provides a complete implementation of CRUD operations with:
 * <ul>
 *   <li>Synchronous and asynchronous operations</li>
 *   <li>Batch processing</li>
 *   <li>Type-safe query building</li>
 *   <li>Specification pattern support</li>
 *   <li>Transaction management and exception classification</li>
 *   <li>Shortcuts such as {@link #findByIdOrThrow(Object)}, {@link #findByIdOrCreate(Object, Supplier)}
 *       and {@link #createOrUpdate(Object, Function)}</li>
 * </ul>
 * <p>
 * <b>Example Usage:</b>
 * <pre>{@code
 * public class UserRepository extends AbstractCrudRepository<User, Long> {
 *     public UserRepository(ExecutorService executor, EntityManagerFactory emf, Class<User> entityClass) {
 *         super(executor, emf, entityClass);
 *     }
 * }
 * 
 *
 * var user = userRepo.findByIdOrThrow(1L);
 * var newUser = userRepo.findByIdOrCreate(999L, () -> new User("default"));
 * var page = userRepo.query().and("active", true).getPage(0, 20);
 * }</pre>
 *
 * @param <T> the entity type
 * @param <I> the ID type
 * @author JEHibernate
 * @since 1.0
 */

public abstract class AbstractCrudRepository<T, I> implements QueryableRepository<T, I> {
    
    private static final String LOAD_GRAPH_HINT = "jakarta.persistence.loadgraph";

    /** IDs per statement; stays below the bind-parameter limit of every database (SQL Server: 2100). */
    private static final int ID_CHUNK_SIZE = 1000;

    protected final Class<T> entityClass;
    protected final EntityManagerFactory entityManagerFactory;
    protected final ExecutorService executorService;
    
    /**
     * Constructs a new AbstractCrudRepository.
     *
     * @param executorService the executor service for async operations (typically virtual thread executor)
     * @param entityManagerFactory the JPA entity manager factory
     * @param entityClass the entity class type
     */
    protected AbstractCrudRepository(
        ExecutorService executorService,
        EntityManagerFactory entityManagerFactory,
        Class<T> entityClass
    ) {
        this.executorService = executorService;
        this.entityManagerFactory = entityManagerFactory;
        this.entityClass = entityClass;
    }

    /**
     * Constructs a repository that infers its entity class from the generic type argument, so
     * subclasses need not pass {@code Class<T>} explicitly:
     * <pre>{@code
     * public class WarpRepository extends AbstractCrudRepository<Warp, Long> {
     *     public WarpRepository(ExecutorService executor, EntityManagerFactory emf) {
     *         super(executor, emf);   // Warp is resolved by reflection
     *     }
     * }
     * }</pre>
     * The type is resolved from the concrete class's generic superclass chain (including an
     * intermediate {@link AbstractCachedRepository}). Use the explicit
     * {@link #AbstractCrudRepository(ExecutorService, EntityManagerFactory, Class)} constructor for
     * repositories whose entity type cannot be resolved this way (e.g. a raw, non-parameterized
     * subclass).
     *
     * @param executorService the executor service for async operations
     * @param entityManagerFactory the JPA entity manager factory
     * @throws RepositoryException if the entity type cannot be resolved
     */
    @SuppressWarnings("unchecked")
    protected AbstractCrudRepository(
        ExecutorService executorService,
        EntityManagerFactory entityManagerFactory
    ) {
        this.executorService = executorService;
        this.entityManagerFactory = entityManagerFactory;
        this.entityClass = (Class<T>) EntityTypeResolver.resolve(getClass())
            .orElseThrow(() -> new RepositoryException(
                "Could not resolve the entity class for " + getClass().getName()
                    + "; pass it explicitly via super(executor, emf, EntityType.class)."));
    }

    @Override
    public T create(T entity) {
        return executeInTransaction(em -> {
            em.persist(entity);
            return entity;
        });
    }
    
    @Override
    public List<T> createAll(Collection<T> entities) {
        if (entities.isEmpty()) {
            return List.of();
        }
        return executeInTransaction(em -> {
            entities.forEach(em::persist);
            return new ArrayList<>(entities);
        });
    }
    
    @Override
    public CompletableFuture<T> createAsync(T entity) {
        return CompletableFuture.supplyAsync(() -> create(entity), executorService);
    }
    
    @Override
    public CompletableFuture<List<T>> createAllAsync(Collection<T> entities) {
        return CompletableFuture.supplyAsync(() -> createAll(entities), executorService);
    }
    
    @Override
    public Optional<T> findById(I id) {
        return executeReadOnly(em -> Optional.ofNullable(em.find(entityClass, id)));
    }

    /**
     * Finds an entity by ID or throws an exception if not found.
     * <p>
     * <pre>{@code
     * User user = repo.findByIdOrThrow(1L);
     * }</pre>
     *
     * @param id the entity ID
     * @return the entity
     * @throws EntityNotFoundException if the entity is not found
     */
    public T findByIdOrThrow(I id) {
        return findById(id)
            .orElseThrow(() -> new EntityNotFoundException(entityClass, id));
    }

    /**
     * Finds an entity by ID or creates a new one if not found.
     * <p>
     * The supplier is only called if the entity is not found (lazy evaluation).
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * User user = repo.findByIdOrCreate(999L, () -> new User("default", "default@example.com"));
     * }</pre>
     *
     * @param id the entity ID to search for
     * @param creator supplier to create new entity if not found
     * @return existing entity or newly created entity
     */
    public T findByIdOrCreate(I id, Supplier<T> creator) {
        return findById(id)
            .orElseGet(() -> create(creator.get()));
    }

    @Override
    public CompletableFuture<Optional<T>> findByIdAsync(I id) {
        return CompletableFuture.supplyAsync(() -> findById(id), executorService);
    }

    /**
     * Finds an entity by ID and eagerly fetches the given association paths in a single query,
     * avoiding the N+1 problem without needing a session scope.
     * <p>
     * Paths may be nested with dots, e.g. {@code "orders.items"}. The graph is applied as a JPA
     * {@code loadgraph} hint, so listed attributes are fetched eagerly while everything else keeps
     * its mapped fetch type.
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * Optional<Order> order = orderRepo.findByIdWithGraph(1L, "items");
     * order.ifPresent(o -> o.getItems().size()); // already loaded, no extra query
     * }</pre>
     *
     * @param id             the entity ID
     * @param attributePaths association paths to fetch (dot-separated for nested paths)
     * @return the entity with the requested associations loaded, or empty if not found
     */
    public Optional<T> findByIdWithGraph(I id, String... attributePaths) {
        return executeReadOnly(em -> {
            EntityGraph<T> graph = buildEntityGraph(em, attributePaths);
            return Optional.ofNullable(em.find(entityClass, id, Map.of(LOAD_GRAPH_HINT, graph)));
        });
    }

    /**
     * Finds an entity by ID using a {@link jakarta.persistence.NamedEntityGraph} defined on the
     * entity, applied as a {@code loadgraph} hint.
     *
     * @param id              the entity ID
     * @param entityGraphName the name of a {@code @NamedEntityGraph} declared on the entity
     * @return the entity with the named graph loaded, or empty if not found
     */
    public Optional<T> findByIdWithNamedGraph(I id, String entityGraphName) {
        return executeReadOnly(em -> {
            EntityGraph<?> graph = em.getEntityGraph(entityGraphName);
            return Optional.ofNullable(em.find(entityClass, id, Map.of(LOAD_GRAPH_HINT, graph)));
        });
    }

    /**
     * Loads all entities, eagerly fetching the given association paths in a single query.
     * Use for bounded bulk reads where the N+1 problem would otherwise occur.
     *
     * @param attributePaths association paths to fetch (dot-separated for nested paths)
     * @return all entities with the requested associations loaded
     */
    public List<T> findAllWithGraph(String... attributePaths) {
        return executeReadOnly(em -> {
            EntityGraph<T> graph = buildEntityGraph(em, attributePaths);
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<T> cq = cb.createQuery(entityClass);
            cq.select(cq.from(entityClass));
            return em.createQuery(cq)
                .setHint(LOAD_GRAPH_HINT, graph)
                .getResultList();
        });
    }

    private EntityGraph<T> buildEntityGraph(EntityManager em, String... attributePaths) {
        EntityGraph<T> graph = em.createEntityGraph(entityClass);
        for (String path : attributePaths) {
            addPath(graph, path.split("\\."));
        }
        return graph;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private void addPath(EntityGraph<T> graph, String[] segments) {
        if (segments.length == 1) {
            graph.addAttributeNodes(segments[0]);
            return;
        }
        Subgraph subgraph = graph.addSubgraph(segments[0]);
        for (int i = 1; i < segments.length - 1; i++) {
            subgraph = subgraph.addSubgraph(segments[i]);
        }
        subgraph.addAttributeNodes(segments[segments.length - 1]);
    }
    
    @Override
    public List<T> findAll() {
        return executeReadOnly(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<T> cq = cb.createQuery(entityClass);
            cq.select(cq.from(entityClass));
            return em.createQuery(cq).getResultList();
        });
    }
    
    @Override
    public List<T> findAll(int pageNumber, int pageSize) {
        return executeReadOnly(em -> QueryBuilder.within(entityClass, em).page(pageNumber, pageSize).list());
    }
    
    @Override
    public CompletableFuture<List<T>> findAllAsync() {
        return CompletableFuture.supplyAsync(this::findAll, executorService);
    }
    
    @Override
    public CompletableFuture<List<T>> findAllAsync(int pageNumber, int pageSize) {
        return CompletableFuture.supplyAsync(() -> findAll(pageNumber, pageSize), executorService);
    }
    
    @Override
    public List<T> findAllById(Collection<I> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        List<I> distinctIds = ids.stream().distinct().toList();
        return executeReadOnly(em -> loadAll(em, distinctIds).stream().filter(Objects::nonNull).toList());
    }
    
    @Override
    public T update(T entity) {
        return executeInTransaction(em -> em.merge(entity));
    }
    
    @Override
    public List<T> updateAll(Collection<T> entities) {
        if (entities.isEmpty()) {
            return List.of();
        }
        return executeInTransaction(em -> {
            preloadForMerge(em, entities);
            List<T> result = new ArrayList<>(entities.size());
            for (T entity : entities) {
                result.add(em.merge(entity));
            }
            return result;
        });
    }
    
    @Override
    public CompletableFuture<T> updateAsync(T entity) {
        return CompletableFuture.supplyAsync(() -> update(entity), executorService);
    }
    
    @Override
    public T save(T entity) {
        return executeInTransaction(em -> persistOrMerge(em, entity));
    }

    private T persistOrMerge(EntityManager em, T entity) {
        if (isNew(entity)) {
            em.persist(entity);
            return entity;
        }
        return em.merge(entity);
    }

    private boolean isNew(T entity) {
        if (entity instanceof Identifiable<?> identifiable) {
            return identifiable.isNew();
        }
        Object id = identifierOf(entity);
        // A primitive ID that was never assigned reads as 0.
        return id == null || (id instanceof Number number && number.longValue() == 0);
    }

    /**
     * Returns the entity's ID, whatever its {@code @Id} attribute is called.
     *
     * @param entity the entity
     * @return the ID, or {@code null} if none is assigned
     */
    protected Object identifierOf(T entity) {
        return entity instanceof Identifiable<?> identifiable
            ? identifiable.getId()
            : entityManagerFactory.getPersistenceUnitUtil().getIdentifier(entity);
    }

    /**
     * Loads the current state of all given entities with a few {@code IN} queries. {@code merge} then
     * finds each one in the persistence context instead of selecting them one at a time.
     */
    private void preloadForMerge(EntityManager em, Collection<T> entities) {
        List<Object> ids = entities.stream()
            .filter(entity -> !isNew(entity))
            .map(this::identifierOf)
            .filter(Objects::nonNull)
            .distinct()
            .toList();
        if (ids.size() > 1) {
            loadAll(em, ids);
        }
    }

    /** Loads entities in the order of their IDs, with {@code null} for IDs that do not exist. */
    private List<T> loadAll(EntityManager em, List<?> ids) {
        return em.unwrap(Session.class).findMultiple(entityClass, ids, new BatchSize(ID_CHUNK_SIZE));
    }
    
    /**
     * Creates or updates an entity based on whether it has an ID.
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * Product product = new Product("Widget", 29.99);
     * product.setId(1L);
     * Product saved = repo.createOrUpdate(product, Product::getId);
     * }</pre>
     *
     * @param entity the entity to save
     * @param idExtractor function to extract ID from entity
     * @return the saved entity
     */
    public T createOrUpdate(T entity, Function<T, I> idExtractor) {
        return Optional.ofNullable(idExtractor.apply(entity))
            .flatMap(this::findById)
            .map(existing -> update(entity))
            .orElseGet(() -> create(entity));
    }
    
    /**
     * Finds all entities matching the given in-memory predicate.
     * <p>
     * <b>⚠ Full-table scan.</b> This method calls {@link #findAll()} and filters the result in Java,
     * so it loads <em>every</em> row of the table into memory regardless of how many match. It is only
     * appropriate for small or already-cached tables. For anything that can grow, filter in SQL with
     * {@link #query()} or {@link #findAll(Specification)} instead — they push the predicate to the
     * database and return only matching rows.
     * <p>
     * <b>Example (small/cached data only):</b>
     * <pre>{@code
     * List<Role> adminRoles = roleRepo.findAllMatching(Role::isAdmin);
     * }</pre>
     *
     * @param predicate the in-memory filter predicate
     * @return filtered list of entities
     * @apiNote Prefer {@link #findAll(Specification)} or {@link #query()} for database-level filtering.
     */
    public List<T> findAllMatching(Predicate<T> predicate) {
        return findAll().stream()
            .filter(predicate)
            .toList();
    }
    
    @Override
    public void delete(I id) {
        executeInTransaction(em -> {
            T entity = em.find(entityClass, id);
            if (entity != null) {
                em.remove(entity);
            }
            return null;
        });
    }
    
    @Override
    public void deleteAll(Collection<I> ids) {
        if (ids.isEmpty()) {
            return;
        }
        List<I> allIds = List.copyOf(ids);
        executeInTransaction(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            for (int from = 0; from < allIds.size(); from += ID_CHUNK_SIZE) {
                var chunk = allIds.subList(from, Math.min(from + ID_CHUNK_SIZE, allIds.size()));
                var delete = cb.createCriteriaDelete(entityClass);
                delete.where(delete.from(entityClass).get("id").in(chunk));
                em.createQuery(delete).executeUpdate();
            }
            return null;
        });
    }
    
    @Override
    public CompletableFuture<Void> deleteAsync(I id) {
        return CompletableFuture.runAsync(() -> delete(id), executorService);
    }
    
    @Override
    public boolean exists(I id) {
        return executeReadOnly(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Long> cq = cb.createQuery(Long.class);
            Root<T> root = cq.from(entityClass);
            cq.select(cb.literal(1L)).where(cb.equal(root.get("id"), id));
            return !em.createQuery(cq).setMaxResults(1).getResultList().isEmpty();
        });
    }
    
    @Override
    public long count() {
        return executeReadOnly(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Long> cq = cb.createQuery(Long.class);
            cq.select(cb.count(cq.from(entityClass)));
            return em.createQuery(cq).getSingleResult();
        });
    }
    
    @Override
    public QueryBuilder<T> query() {
        return new QueryBuilder<>(entityClass, entityManagerFactory::createEntityManager, executorService);
    }
    
    @Override
    public Optional<T> findOne(Specification<T> spec) {
        return executeReadOnly(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<T> cq = cb.createQuery(entityClass);
            Root<T> root = cq.from(entityClass);
            cq.select(root).where(spec.toPredicate(root, cq, cb));
            return em.createQuery(cq).setMaxResults(1).getResultList().stream().findFirst();
        });
    }
    
    @Override
    public List<T> findAll(Specification<T> spec) {
        return executeReadOnly(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<T> cq = cb.createQuery(entityClass);
            Root<T> root = cq.from(entityClass);
            cq.select(root).where(spec.toPredicate(root, cq, cb));
            return em.createQuery(cq).getResultList();
        });
    }
    
    @Override
    public long count(Specification<T> spec) {
        return executeReadOnly(em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Long> cq = cb.createQuery(Long.class);
            Root<T> root = cq.from(entityClass);
            cq.select(cb.count(root)).where(spec.toPredicate(root, cq, cb));
            return em.createQuery(cq).getSingleResult();
        });
    }

    @Override
    public boolean existsBy(Specification<T> spec) {
        return executeReadOnly(em -> QueryBuilder.within(entityClass, em).where(spec).exists());
    }

    @Override
    public List<T> saveAll(Collection<T> entities) {
        if (entities.isEmpty()) {
            return List.of();
        }
        return executeInTransaction(em -> {
            preloadForMerge(em, entities);
            List<T> result = new ArrayList<>(entities.size());
            for (T entity : entities) {
                result.add(persistOrMerge(em, entity));
            }
            return result;
        });
    }

    @Override
    public void deleteEntity(T entity) {
        executeInTransaction(em -> {
            T managed = em.contains(entity) ? entity : em.merge(entity);
            em.remove(managed);
            return null;
        });
    }

    @Override
    public CompletableFuture<List<T>> saveAllAsync(Collection<T> entities) {
        return CompletableFuture.supplyAsync(() -> saveAll(entities), executorService);
    }

    @Override
    public CompletableFuture<Void> deleteEntityAsync(T entity) {
        return CompletableFuture.runAsync(() -> deleteEntity(entity), executorService);
    }

    /**
     * Returns the current database state of an entity. The given instance is left unchanged.
     *
     * @param entity the entity to refresh, which may be stale
     * @return a freshly loaded instance
     * @throws EntityNotFoundException if the row no longer exists
     */
    public T refresh(T entity) {
        Object id = identifierOf(entity);
        return executeInTransaction(em -> {
            T managed = em.find(entityClass, id, CacheRetrieveMode.BYPASS);
            if (managed == null) {
                throw new EntityNotFoundException(entityClass, id);
            }
            return managed;
        });
    }

    /**
     * Executes work within a session-scoped transaction where the EntityManager remains open
     * for the entire callback. This enables lazy loading of associations.
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * User user = userRepo.withSession(session -> {
     *     User u = session.find(User.class, 1L).orElseThrow();
     *     u.getOrders().size(); // lazy loading works!
     *     return u;
     * });
     * }</pre>
     *
     * @param <R>  the return type
     * @param work the work to execute within the session
     * @return the result of the work
     * @throws TransactionException if the transaction fails
     */
    public <R> R withSession(Function<SessionContext, R> work) {
        return new TransactionTemplate(entityManagerFactory).execute(em -> work.apply(new SessionContext(em)));
    }

    /**
     * Executes a void action within a session-scoped transaction.
     *
     * @param work the work to execute
     * @throws TransactionException if the transaction fails
     */
    public void withSessionVoid(Consumer<SessionContext> work) {
        withSession(session -> {
            work.accept(session);
            return null;
        });
    }

    /**
     * Executes read-only work within a session where the EntityManager remains open
     * for the entire callback. No transaction is started, and entities are loaded read-only.
     * Lazy loading of associations works within this scope.
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * List<Order> orders = userRepo.withReadOnly(session -> {
     *     User user = session.find(User.class, 1L).orElseThrow();
     *     return new ArrayList<>(user.getOrders()); // copy before session closes
     * });
     * }</pre>
     *
     * @param <R>  the return type
     * @param work the read-only work to execute
     * @return the result of the work
     */
    public <R> R withReadOnly(Function<SessionContext, R> work) {
        return new TransactionTemplate(entityManagerFactory).executeReadOnly(em -> work.apply(new SessionContext(em)));
    }

    /**
     * Executes an action within a transaction and returns a result.
     * <p>
     * Failures roll back the transaction and are mapped as follows; JEHibernate exceptions thrown by
     * the action itself pass through unchanged.
     * <ul>
     *   <li>{@link PersistenceException} → {@link TransactionException}</li>
     *   <li>{@link IllegalArgumentException} → {@link ValidationException}</li>
     *   <li>{@link RuntimeException} → {@link TransactionException}</li>
     * </ul>
     *
     * @param <R> the return type
     * @param action the action to execute within transaction
     * @return the result of the action
     * @throws TransactionException if transaction fails
     * @throws ValidationException if validation fails
     */
    protected <R> R executeInTransaction(Function<EntityManager, R> action) {
        EntityManager em = entityManagerFactory.createEntityManager();
        long start = System.nanoTime();
        try (em) {
            R result = TransactionTemplate.inTransaction(em, action);
            QueryLogger.logDuration(entityClass.getSimpleName() + " transaction", start);
            return result;
        } catch (Exception e) {
            throw TransactionTemplate.classifyException(e);
        }
    }

    /**
     * As {@link #executeInTransaction(Function)}, for work that only reads: entities are loaded
     * without the snapshots Hibernate needs for dirty checking. Do not modify data in {@code action}.
     *
     * @param <R>    the return type
     * @param action the reading action
     * @return the result of the action
     */
    protected <R> R executeReadOnly(Function<EntityManager, R> action) {
        return executeInTransaction(em -> {
            TransactionTemplate.markReadOnly(em);
            return action.apply(em);
        });
    }
    
    /**
     * Gets the entity class type.
     * <p>
     * This method is protected to allow subclasses to access the entity class
     * for reflection or metadata purposes.
     *
     * @return the entity class
     */
    protected Class<T> getEntityClass() {
        return entityClass;
    }
    
    /**
     * Gets the executor service used for async operations.
     * <p>
     * This method is protected to allow subclasses to use the same executor
     * for custom async operations.
     *
     * @return the executor service
     */
    protected ExecutorService getExecutorService() {
        return executorService;
    }
}
