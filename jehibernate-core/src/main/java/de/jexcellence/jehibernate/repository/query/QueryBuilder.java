package de.jexcellence.jehibernate.repository.query;

import de.jexcellence.jehibernate.logging.QueryLogger;
import de.jexcellence.jehibernate.transaction.TransactionTemplate;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.FetchParent;
import jakarta.persistence.criteria.From;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Selection;
import jakarta.persistence.criteria.Subquery;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.Type;
import org.hibernate.Hibernate;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.jpa.HibernateHints;
import org.hibernate.metamodel.spi.MappingMetamodelImplementor;
import org.hibernate.persister.entity.EntityPersister;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Fluent, type-safe query builder for constructing JPA Criteria queries.
 * <p>
 * QueryBuilder provides a clean, readable API for building complex queries without
 * writing JPQL or SQL. It supports filtering, multi-field sorting, pagination,
 * fetch joins (N+1 prevention), streaming, and async execution.
 * <p>
 * <b>Features:</b>
 * <ul>
 *   <li>Type-safe query construction via Criteria API</li>
 *   <li>AND and OR conditions</li>
 *   <li>Multiple sort fields</li>
 *   <li>Fetch joins to prevent N+1 queries</li>
 *   <li>Offset pagination with totals ({@link #getPage}) and keyset pagination whose cost does not
 *       grow with the page number ({@link #getPageAfter})</li>
 *   <li>Projections that read only the columns you need ({@link #listAs}, {@link #listValues})</li>
 *   <li>Streaming for large datasets</li>
 *   <li>Async execution with CompletableFuture</li>
 * </ul>
 * <p>
 * <b>Basic Example:</b>
 * <pre>{@code
 * var users = userRepo.query()
 *     .and("active", true)
 *     .like("email", "%@gmail.com")
 *     .greaterThan("age", 18)
 *     .orderByDesc("createdAt")
 *     .orderBy("username")
 *     .limit(10)
 *     .list();
 * }</pre>
 * <p>
 * <b>OR Conditions:</b>
 * <pre>{@code
 * var users = userRepo.query()
 *     .and("active", true)
 *     .or("role", "ADMIN")
 *     .or("role", "MODERATOR")
 *     .list();
 * // SQL: WHERE active = true AND (role = 'ADMIN' OR role = 'MODERATOR')
 * }</pre>
 * <p>
 * <b>Fetch Joins (N+1 prevention):</b>
 * <pre>{@code
 * var users = userRepo.query()
 *     .fetch("orders")           // INNER JOIN FETCH
 *     .fetchLeft("profile")      // LEFT JOIN FETCH
 *     .and("active", true)
 *     .list();
 * }</pre>
 * <p>
 * <b>Streaming (large datasets):</b>
 * <pre>{@code
 * try (var stream = userRepo.query().and("active", true).stream()) {
 *     stream.filter(u -> u.getAge() > 18)
 *           .forEach(this::process);
 * }
 * }</pre>
 * <p>
 * <b>Thread Safety:</b> QueryBuilder instances are NOT thread-safe. Create a new
 * instance for each query.
 *
 * @param <T> the entity type
 * @since 1.0
 * @see Specification
 * @see PageResult
 */
public final class QueryBuilder<T> {

    private static final int STREAM_FETCH_SIZE = 500;

    private final Class<T> entityClass;
    private final Supplier<EntityManager> entityManagerSupplier;
    private final boolean ownsEntityManager;
    private final ExecutorService executorService;
    private final List<Specification<T>> andSpecifications = new ArrayList<>();
    private final List<Specification<T>> orSpecifications = new ArrayList<>();
    private final List<SortOrder> sortOrders = new ArrayList<>();
    private final List<FetchRequest> fetchRequests = new ArrayList<>();
    private int offset = 0;
    private int limit = Integer.MAX_VALUE;
    private boolean paged;

    private record SortOrder(String field, boolean ascending) {}
    private record FetchRequest(String association, JoinType joinType) {}

    /**
     * Creates a builder that opens an {@link EntityManager} per execution and closes it afterwards.
     *
     * @param entityClass           the entity to query
     * @param entityManagerSupplier opens a new EntityManager
     * @param executorService       runs the {@code *Async} variants
     */
    public QueryBuilder(
        Class<T> entityClass,
        Supplier<EntityManager> entityManagerSupplier,
        ExecutorService executorService
    ) {
        this(entityClass, entityManagerSupplier, executorService, true);
    }

    private QueryBuilder(
        Class<T> entityClass,
        Supplier<EntityManager> entityManagerSupplier,
        ExecutorService executorService,
        boolean ownsEntityManager
    ) {
        this.entityClass = entityClass;
        this.entityManagerSupplier = entityManagerSupplier;
        this.executorService = executorService;
        this.ownsEntityManager = ownsEntityManager;
    }

    /**
     * Creates a builder that runs inside an existing session: results are managed by
     * {@code entityManager}, which stays open. The {@code *Async} variants are not available, since
     * an EntityManager must not be shared between threads.
     *
     * @param <E>           the entity type
     * @param entityClass   the entity to query
     * @param entityManager the open EntityManager to run on
     * @return a builder bound to {@code entityManager}
     */
    public static <E> QueryBuilder<E> within(Class<E> entityClass, EntityManager entityManager) {
        return new QueryBuilder<>(entityClass, () -> entityManager, null, false);
    }

    // --- AND conditions ---

    public QueryBuilder<T> where(Specification<T> spec) {
        andSpecifications.add(spec);
        return this;
    }

    public QueryBuilder<T> and(String field, Object value) {
        return where(Specifications.equalTo(field, value));
    }

    public QueryBuilder<T> like(String field, String pattern) {
        return where(Specifications.like(field, pattern));
    }

    public QueryBuilder<T> in(String field, Collection<?> values) {
        return where(Specifications.in(field, values));
    }

    public QueryBuilder<T> between(String field, Comparable<?> start, Comparable<?> end) {
        return where(Specifications.between(field, start, end));
    }

    public QueryBuilder<T> isNull(String field) {
        return where(Specifications.isNull(field));
    }

    public QueryBuilder<T> isNotNull(String field) {
        return where(Specifications.isNotNull(field));
    }

    public QueryBuilder<T> greaterThan(String field, Comparable<?> value) {
        return where(Specifications.greaterThan(field, value));
    }

    public QueryBuilder<T> lessThan(String field, Comparable<?> value) {
        return where(Specifications.lessThan(field, value));
    }

    public QueryBuilder<T> greaterThanOrEqual(String field, Comparable<?> value) {
        return where(Specifications.greaterThanOrEqual(field, value));
    }

    public QueryBuilder<T> lessThanOrEqual(String field, Comparable<?> value) {
        return where(Specifications.lessThanOrEqual(field, value));
    }

    public QueryBuilder<T> notEqual(String field, Object value) {
        return where(Specifications.notEqualTo(field, value));
    }

    // --- OR conditions ---

    /**
     * Adds an OR condition. Multiple OR conditions are combined with OR logic.
     * The final predicate is: {@code AND(all_and_conditions) AND (OR(all_or_conditions))}.
     *
     * @param field the field name
     * @param value the value to compare
     * @return this builder for chaining
     */
    public QueryBuilder<T> or(String field, Object value) {
        return orWhere(Specifications.equalTo(field, value));
    }

    /**
     * Adds an OR specification. Multiple OR specs are combined with OR logic.
     *
     * @param spec the specification
     * @return this builder for chaining
     */
    public QueryBuilder<T> orWhere(Specification<T> spec) {
        orSpecifications.add(spec);
        return this;
    }

    public QueryBuilder<T> orLike(String field, String pattern) {
        return orWhere(Specifications.like(field, pattern));
    }

    // --- Sorting (multiple fields supported) ---

    /**
     * Adds an ascending sort order. Multiple calls accumulate sort orders.
     *
     * @param field the field to sort by
     * @return this builder for chaining
     */
    public QueryBuilder<T> orderBy(String field) {
        sortOrders.add(new SortOrder(field, true));
        return this;
    }

    /**
     * Adds a descending sort order. Multiple calls accumulate sort orders.
     *
     * @param field the field to sort by
     * @return this builder for chaining
     */
    public QueryBuilder<T> orderByDesc(String field) {
        sortOrders.add(new SortOrder(field, false));
        return this;
    }

    // --- Fetch joins (N+1 prevention) ---

    /**
     * Adds an INNER JOIN FETCH for an association. Prevents N+1 queries by
     * loading the association in the same SQL query. Entities without the association are left out.
     *
     * @param association the association name (e.g., "orders"), or a dotted path (e.g., "orders.items")
     * @return this builder for chaining
     */
    public QueryBuilder<T> fetch(String association) {
        fetchRequests.add(new FetchRequest(association, JoinType.INNER));
        return this;
    }

    /**
     * Adds a LEFT JOIN FETCH for an association. Use when the association may be null.
     *
     * @param association the association name, or a dotted path
     * @return this builder for chaining
     */
    public QueryBuilder<T> fetchLeft(String association) {
        fetchRequests.add(new FetchRequest(association, JoinType.LEFT));
        return this;
    }

    // --- Pagination ---

    public QueryBuilder<T> offset(int offset) {
        this.offset = Math.max(0, offset);
        this.paged = true;
        return this;
    }

    public QueryBuilder<T> limit(int limit) {
        this.limit = Math.max(1, limit);
        return this;
    }

    public QueryBuilder<T> page(int pageNumber, int pageSize) {
        this.offset = firstRowOf(Math.max(0, pageNumber), Math.max(1, pageSize));
        this.limit = Math.max(1, pageSize);
        this.paged = true;
        return this;
    }

    // --- Execution ---

    /**
     * Runs the query. If {@link #offset} or {@link #page} was used, the ID is appended to the sort
     * order, because without a unique order rows may repeat or go missing between pages.
     *
     * @return the matching entities
     */
    public List<T> list() {
        return execute("list", em -> createQuery(em, paged, offset, limit).getResultList());
    }

    /**
     * Returns one page together with the total number of matching rows. The ID is appended to the
     * sort order to keep pages disjoint.
     * <p>
     * The total is derived from the page itself when the page is the last one; otherwise a second
     * {@code COUNT} query runs in the same session. The database still has to walk past all skipped
     * rows, so for deep or endless scrolling use {@link #getPageAfter(Keyset, int)}.
     *
     * @param pageNumber the page number (zero-based)
     * @param pageSize   the page size
     * @return PageResult containing the data and pagination info
     */
    public PageResult<T> getPage(int pageNumber, int pageSize) {
        int safePageNumber = Math.max(0, pageNumber);
        int safePageSize = Math.max(1, pageSize);
        int firstRow = firstRowOf(safePageNumber, safePageSize);

        return execute("getPage", em -> {
            List<T> content = createQuery(em, true, firstRow, safePageSize).getResultList();
            boolean endReached = content.size() < safePageSize && (firstRow == 0 || !content.isEmpty());
            long total = endReached ? (long) firstRow + content.size() : countRows(em);
            return new PageResult<>(content, total, safePageNumber, safePageSize);
        });
    }

    /**
     * Returns the page that follows a given position (keyset or "seek" pagination). Instead of
     * skipping rows, the query continues with a {@code WHERE} condition on the sort columns, so with
     * a matching index every page costs the same, however far in it is. Rows inserted or deleted
     * meanwhile do not shift later pages.
     * <pre>{@code
     * Keyset position = null;
     * do {
     *     var page = playerRepo.query().and("active", true).orderByDesc("score").getPageAfter(position, 500);
     *     page.content().forEach(this::process);
     *     position = page.next();
     * } while (position != null);
     * }</pre>
     * The ID is appended to the sort order as a tie-breaker; without {@code orderBy} the result is
     * sorted by ID. {@link #offset} and {@link #limit} are ignored.
     * <p>
     * <b>Rows whose sort column is {@code NULL} are left out</b>, since SQL cannot compare them with
     * a position. Sort by columns that are always set.
     *
     * @param position the position to continue from, or {@code null} for the first page
     * @param pageSize the page size
     * @return the page and the position to continue from
     * @throws IllegalArgumentException if {@code position} belongs to a query with another sort order
     * @throws IllegalStateException    if the entity has no single-column ID
     */
    public KeysetPage<T> getPageAfter(Keyset position, int pageSize) {
        int safePageSize = Math.max(1, pageSize);
        return execute("getPageAfter", em -> {
            List<SortOrder> sorts = uniqueSortOrders(em);
            if (sorts.stream().noneMatch(sort -> isId(em, sort))) {
                throw new IllegalStateException(
                    "Keyset pagination requires a single-column ID: " + entityClass.getName());
            }
            if (position != null && position.values().size() != sorts.size()) {
                throw new IllegalArgumentException("The position belongs to a query with another sort order");
            }

            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<T> cq = cb.createQuery(entityClass);
            Root<T> root = cq.from(entityClass);
            applyFetches(root);

            List<Predicate> predicates = predicates(cb, cq, root, true);
            sorts.stream()
                .filter(sort -> !isId(em, sort))
                .forEach(sort -> predicates.add(cb.isNotNull(Specifications.resolvePath(root, sort.field()))));
            if (position != null) {
                predicates.add(isAfter(cb, root, sorts, position));
            }
            cq.select(root)
                .where(predicates.toArray(Predicate[]::new))
                .orderBy(orders(cb, root, sorts));

            // One extra row tells whether another page follows.
            List<T> rows = em.createQuery(cq).setMaxResults(safePageSize + 1).getResultList();
            if (rows.size() <= safePageSize) {
                return new KeysetPage<>(rows, null);
            }
            List<T> content = List.copyOf(rows.subList(0, safePageSize));
            return new KeysetPage<>(content, positionOf(em, content.get(safePageSize - 1), sorts));
        });
    }

    /**
     * Returns the first match, or empty. Sort the query if more than one row can match.
     *
     * @return the first matching entity
     */
    public Optional<T> first() {
        return execute("first", em -> createQuery(em, paged, offset, 1).getResultList().stream().findFirst());
    }

    /**
     * Reads selected fields into a record or DTO instead of loading whole entities. Only the listed
     * columns are transferred, and Hibernate does not have to manage the result.
     * <pre>{@code
     * record PlayerScore(UUID id, String username, long score) {}
     *
     * List<PlayerScore> top = playerRepo.query()
     *     .orderByDesc("score").limit(10)
     *     .listAs(PlayerScore.class, "id", "username", "score");
     * }</pre>
     *
     * @param <R>    the record or DTO type
     * @param type   a class with a constructor taking the fields in the given order
     * @param fields the fields to select (dotted paths allowed)
     * @return one instance per matching row
     */
    public <R> List<R> listAs(Class<R> type, String... fields) {
        return execute("listAs", em -> project(em, type, (cb, root) -> cb.construct(type, Arrays.stream(fields)
            .map(field -> Specifications.<Object>resolvePath(root, field))
            .toArray(Selection<?>[]::new))));
    }

    /**
     * Reads the values of a single field, e.g. {@code listValues("email", String.class)}.
     *
     * @param <V>   the field type
     * @param field the field to select (dotted path allowed)
     * @param type  the field type
     * @return one value per matching row
     */
    public <V> List<V> listValues(String field, Class<V> type) {
        return execute("listValues", em -> project(em, type, (cb, root) -> Specifications.resolvePath(root, field)));
    }

    public long count() {
        return execute("count", this::countRows);
    }

    /**
     * Checks whether any row matches. The database can stop at the first match.
     *
     * @return true if at least one row matches
     */
    public boolean exists() {
        return execute("exists", em -> {
            CriteriaBuilder cb = em.getCriteriaBuilder();
            CriteriaQuery<Integer> cq = cb.createQuery(Integer.class);
            Root<T> root = cq.from(entityClass);
            cq.select(cb.literal(1)).where(predicates(cb, cq, root, true).toArray(Predicate[]::new));
            return !em.createQuery(cq).setMaxResults(1).getResultList().isEmpty();
        });
    }

    /**
     * Returns a stream of results that is read from the database in chunks instead of all at once.
     * Closing the stream closes the underlying EntityManager.
     * <b>Must be used with try-with-resources.</b>
     * <p>
     * MySQL's driver ignores the chunk size and buffers the whole result unless the JDBC URL contains
     * {@code useCursorFetch=true}; PostgreSQL's does so on connections with autocommit on, which only an
     * externally supplied {@code DataSource} can have. For batch jobs, {@link #getPageAfter} does not hold a connection
     * while rows are being processed.
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * try (var stream = repo.query().and("active", true).stream()) {
     *     stream.forEach(this::process);
     * }
     * }</pre>
     *
     * @return a closeable stream of entities
     */
    public Stream<T> stream() {
        EntityManager em = openEntityManager();
        try {
            Stream<T> results = createQuery(em, paged, offset, limit)
                .setHint(HibernateHints.HINT_FETCH_SIZE, STREAM_FETCH_SIZE)
                .getResultStream();
            return ownsEntityManager ? results.onClose(em::close) : results;
        } catch (RuntimeException e) {
            closeIfOwned(em);
            throw e;
        }
    }

    // --- Async ---

    public CompletableFuture<List<T>> listAsync() {
        return async(this::list);
    }

    public CompletableFuture<Optional<T>> firstAsync() {
        return async(this::first);
    }

    public CompletableFuture<Long> countAsync() {
        return async(this::count);
    }

    public CompletableFuture<PageResult<T>> getPageAsync(int pageNumber, int pageSize) {
        return async(() -> getPage(pageNumber, pageSize));
    }

    public CompletableFuture<KeysetPage<T>> getPageAfterAsync(Keyset position, int pageSize) {
        return async(() -> getPageAfter(position, pageSize));
    }

    // --- Internal ---

    private <R> CompletableFuture<R> async(Supplier<R> work) {
        if (!ownsEntityManager) {
            throw new IllegalStateException(
                "A session-bound query cannot run asynchronously. Use the repository's query() instead.");
        }
        return CompletableFuture.supplyAsync(work, executorService);
    }

    private <R> R execute(String operation, Function<EntityManager, R> work) {
        long start = System.nanoTime();
        EntityManager em = openEntityManager();
        try {
            R result = work.apply(em);
            QueryLogger.logDuration(entityClass.getSimpleName() + "." + operation, start);
            return result;
        } finally {
            closeIfOwned(em);
        }
    }

    private EntityManager openEntityManager() {
        EntityManager em = entityManagerSupplier.get();
        if (ownsEntityManager) {
            // The results are detached right away, so there is nothing to dirty-check.
            TransactionTemplate.markReadOnly(em);
        }
        return em;
    }

    private void closeIfOwned(EntityManager em) {
        if (ownsEntityManager) {
            em.close();
        }
    }

    private TypedQuery<T> createQuery(EntityManager em, boolean uniqueOrder, int firstRow, int maxRows) {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<T> cq = cb.createQuery(entityClass);
        Root<T> root = cq.from(entityClass);
        boolean restricted = firstRow > 0 || maxRows < Integer.MAX_VALUE;

        applyFetches(root);
        cq.select(root)
            .where(predicates(cb, cq, root, restricted).toArray(Predicate[]::new))
            .orderBy(orders(cb, root, uniqueOrder ? uniqueSortOrders(em) : sortOrders));
        return restrict(em.createQuery(cq), firstRow, maxRows);
    }

    private <R> List<R> project(
        EntityManager em, Class<R> type, BiFunction<CriteriaBuilder, Root<T>, Selection<R>> selection) {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<R> cq = cb.createQuery(type);
        Root<T> root = cq.from(entityClass);
        cq.select(selection.apply(cb, root))
            .where(predicates(cb, cq, root, true).toArray(Predicate[]::new))
            .orderBy(orders(cb, root, paged ? uniqueSortOrders(em) : sortOrders));
        return restrict(em.createQuery(cq), offset, limit).getResultList();
    }

    private static <R> TypedQuery<R> restrict(TypedQuery<R> query, int firstRow, int maxRows) {
        if (firstRow > 0) {
            query.setFirstResult(firstRow);
        }
        if (maxRows < Integer.MAX_VALUE) {
            query.setMaxResults(maxRows);
        }
        return query;
    }

    private long countRows(EntityManager em) {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<Long> cq = cb.createQuery(Long.class);
        Root<T> root = cq.from(entityClass);
        cq.select(cb.count(root)).where(predicates(cb, cq, root, true).toArray(Predicate[]::new));
        return em.createQuery(cq).getSingleResult();
    }

    /**
     * Combines all AND conditions with the OR group.
     *
     * @param requireInnerFetches adds an {@code EXISTS} per INNER fetch. Needed wherever the join
     *                            itself does not filter: in counts and projections, which have no
     *                            fetch join, and in limited queries, where Hibernate applies the
     *                            limit before joining collections.
     */
    private List<Predicate> predicates(
        CriteriaBuilder cb, CriteriaQuery<?> cq, Root<T> root, boolean requireInnerFetches) {
        List<Predicate> predicates = new ArrayList<>();
        for (Specification<T> spec : andSpecifications) {
            predicates.add(spec.toPredicate(root, cq, cb));
        }
        if (!orSpecifications.isEmpty()) {
            predicates.add(cb.or(orSpecifications.stream()
                .map(spec -> spec.toPredicate(root, cq, cb))
                .toArray(Predicate[]::new)));
        }
        if (requireInnerFetches) {
            fetchRequests.stream()
                .filter(fetch -> fetch.joinType() == JoinType.INNER)
                .forEach(fetch -> predicates.add(associationExists(cb, cq, root, fetch.association())));
        }
        return predicates;
    }

    private Predicate associationExists(CriteriaBuilder cb, CriteriaQuery<?> cq, Root<T> root, String association) {
        Subquery<Integer> subquery = cq.subquery(Integer.class);
        From<?, ?> from = subquery.correlate(root);
        for (String segment : association.split("\\.")) {
            from = from.join(segment);
        }
        return cb.exists(subquery.select(cb.literal(1)));
    }

    private List<Order> orders(CriteriaBuilder cb, Root<T> root, List<SortOrder> sorts) {
        return sorts.stream()
            .map(sort -> {
                Path<Object> path = Specifications.resolvePath(root, sort.field());
                return sort.ascending() ? cb.asc(path) : cb.desc(path);
            })
            .toList();
    }

    /** The requested sort order, with the ID appended unless it is already part of it. */
    private List<SortOrder> uniqueSortOrders(EntityManager em) {
        String id = idAttribute(em);
        if (id == null || sortOrders.stream().anyMatch(sort -> sort.field().equals(id))) {
            return sortOrders;
        }
        boolean ascending = sortOrders.isEmpty() || sortOrders.get(sortOrders.size() - 1).ascending();
        List<SortOrder> sorts = new ArrayList<>(sortOrders);
        sorts.add(new SortOrder(id, ascending));
        return sorts;
    }

    private boolean isId(EntityManager em, SortOrder sort) {
        return sort.field().equals(idAttribute(em));
    }

    /** The name of the ID attribute, or {@code null} if the entity has a composite ID. */
    private String idAttribute(EntityManager em) {
        EntityType<T> entity = em.getMetamodel().entity(entityClass);
        if (!entity.hasSingleIdAttribute() || entity.getIdType().getPersistenceType() != Type.PersistenceType.BASIC) {
            return null;
        }
        return entity.getId(entity.getIdType().getJavaType()).getName();
    }

    /**
     * "Sorted after {@code position}": {@code (a > ?) OR (a = ? AND b > ?) OR ...}, with the
     * comparison reversed for descending columns.
     */
    private Predicate isAfter(CriteriaBuilder cb, Root<T> root, List<SortOrder> sorts, Keyset position) {
        List<Predicate> alternatives = new ArrayList<>();
        List<Predicate> equalSoFar = new ArrayList<>();
        for (int i = 0; i < sorts.size(); i++) {
            String field = sorts.get(i).field();
            Object value = position.values().get(i);
            List<Predicate> alternative = new ArrayList<>(equalSoFar);
            alternative.add(compare(cb, root, sorts.get(i), value, false));
            alternatives.add(cb.and(alternative.toArray(Predicate[]::new)));
            equalSoFar.add(cb.equal(Specifications.resolvePath(root, field), value));
        }
        Predicate after = cb.or(alternatives.toArray(Predicate[]::new));
        // Logically redundant, but a plain range on the leading column is what lets the database start
        // reading the index at the position; most optimizers do not derive it from the OR.
        return sorts.size() == 1 ? after : cb.and(compare(cb, root, sorts.get(0), position.values().get(0), true), after);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Predicate compare(
        CriteriaBuilder cb, Root<?> root, SortOrder sort, Object value, boolean orEqual) {
        Expression<Comparable> path = Specifications.resolvePath(root, sort.field());
        Comparable comparable = (Comparable) value;
        if (sort.ascending()) {
            return orEqual ? cb.greaterThanOrEqualTo(path, comparable) : cb.greaterThan(path, comparable);
        }
        return orEqual ? cb.lessThanOrEqualTo(path, comparable) : cb.lessThan(path, comparable);
    }

    private static Keyset positionOf(EntityManager em, Object entity, List<SortOrder> sorts) {
        MappingMetamodelImplementor metamodel =
            em.unwrap(SharedSessionContractImplementor.class).getFactory().getMappingMetamodel();
        return new Keyset(sorts.stream().map(sort -> readValue(metamodel, entity, sort.field())).toList());
    }

    /** Reads an attribute value, following to-one associations for dotted paths. */
    private static Object readValue(MappingMetamodelImplementor metamodel, Object entity, String field) {
        Object target = Hibernate.unproxy(entity);
        EntityPersister persister = metamodel.getEntityDescriptor(target.getClass());
        if (field.equals(persister.getIdentifierPropertyName())) {
            return persister.getIdentifier(target);
        }
        int dot = field.indexOf('.');
        Object value = dot < 0 ? null : persister.getPropertyValue(target, field.substring(0, dot));
        return value != null && metamodel.isEntityClass(Hibernate.getClass(value))
            ? readValue(metamodel, value, field.substring(dot + 1))
            : persister.getPropertyValue(target, field);
    }

    private void applyFetches(Root<T> root) {
        for (FetchRequest request : fetchRequests) {
            FetchParent<?, ?> parent = root;
            for (String segment : request.association().split("\\.")) {
                parent = fetchOnce(parent, segment, request.joinType());
            }
        }
    }

    /** Reuses an existing fetch, so that "orders" and "orders.items" do not join orders twice. */
    private static FetchParent<?, ?> fetchOnce(FetchParent<?, ?> parent, String association, JoinType joinType) {
        for (var existing : parent.getFetches()) {
            if (existing.getAttribute().getName().equals(association)) {
                return existing;
            }
        }
        return parent.fetch(association, joinType);
    }

    /** First row of a page, capped instead of overflowing for absurdly large page numbers. */
    private static int firstRowOf(int pageNumber, int pageSize) {
        return (int) Math.min((long) pageNumber * pageSize, Integer.MAX_VALUE);
    }
}
