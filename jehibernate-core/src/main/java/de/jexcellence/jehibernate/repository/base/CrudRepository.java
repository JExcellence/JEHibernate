package de.jexcellence.jehibernate.repository.base;

import java.util.Collection;
import java.util.List;

/**
 * Extended repository interface providing full CRUD operations including batch operations.
 * <p>
 * Extends {@link Repository} with operations on several entities at once. Each batch operation runs in
 * a single transaction, and Hibernate groups the statements into JDBC batches.
 * <p>
 * Entities with database-generated keys ({@code LongIdEntity}) are the exception: Hibernate has to
 * insert them one by one to learn their IDs. For large imports, prefer UUID or assigned IDs.
 * <p>
 * <b>Example Usage:</b>
 * <pre>{@code
 * // Batch create
 * List<User> users = List.of(
 *     new User("alice", "alice@example.com"),
 *     new User("bob", "bob@example.com")
 * );
 * List<User> created = userRepo.createAll(users);
 * 
 * // Pagination
 * List<User> page1 = userRepo.findAll(0, 20);  // First 20 users
 * List<User> page2 = userRepo.findAll(1, 20);  // Next 20 users
 * }</pre>
 *
 * @param <T> the entity type
 * @param <I> the ID type
 * @author JEHibernate
 * @since 1.0
 * @see Repository
 * @see AsyncRepository
 */

public sealed interface CrudRepository<T, I> extends Repository<T, I>
    permits AsyncRepository {
    
    /**
     * Creates a new entity.
     *
     * @param entity the entity to create (must not be null)
     * @return the created entity with generated ID
     */
    T create(T entity);
    
    /**
     * Creates multiple entities in a batch operation.
     * <p>
     * All entities are held in memory until the transaction commits. Split very large imports into
     * several calls.
     *
     * @param entities the entities to create (must not be null or empty)
     * @return list of created entities with generated IDs
     */
    List<T> createAll(Collection<T> entities);
    
    /**
     * Updates an existing entity.
     *
     * @param entity the entity to update (must not be null, must have ID)
     * @return the updated entity
     */
    T update(T entity);
    
    /**
     * Updates multiple entities in a batch operation.
     * <p>
     * The current rows are loaded with a few {@code IN} queries first, not one query per entity.
     *
     * @param entities the entities to update (must not be null or empty)
     * @return list of updated entities
     */
    List<T> updateAll(Collection<T> entities);
    
    /**
     * Deletes multiple entities by their IDs.
     * <p>
     * Runs one DELETE statement per 1000 IDs. The entities are not loaded, so cascades, lifecycle
     * callbacks and version checks do not apply.
     *
     * @param ids the entity IDs to delete (must not be null or empty)
     */
    void deleteAll(Collection<I> ids);

    /**
     * Finds multiple entities by their IDs.
     *
     * @param ids the entity IDs to find (must not be null or empty)
     * @return the entities found, in the order of the given IDs; missing and repeated IDs are skipped
     */
    List<T> findAllById(Collection<I> ids);
    
    /**
     * Saves multiple entities in a batch operation.
     * Each entity is either created (if new) or updated (if existing).
     *
     * @param entities the entities to save
     * @return list of saved entities
     */
    List<T> saveAll(Collection<T> entities);

    /**
     * Deletes an entity instance directly.
     *
     * @param entity the entity to delete (must not be null)
     */
    void deleteEntity(T entity);

    /**
     * Retrieves a page of entities.
     * <p>
     * <b>Example:</b>
     * <pre>{@code
     * List<User> page1 = userRepo.findAll(0, 20);  // First 20 users
     * List<User> page2 = userRepo.findAll(1, 20);  // Next 20 users
     * }</pre>
     *
     * @param pageNumber the page number (0-based)
     * @param pageSize the number of entities per page
     * @return list of entities for the requested page
     */
    List<T> findAll(int pageNumber, int pageSize);
}
