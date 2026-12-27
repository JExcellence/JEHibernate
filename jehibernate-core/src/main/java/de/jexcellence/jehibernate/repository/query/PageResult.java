package de.jexcellence.jehibernate.repository.query;

import java.util.List;

/**
 * Immutable record representing a page of query results with rich pagination metadata.
 * <p>
 * The content list is stored as passed in, not copied.
 * <p>
 * <b>Example Usage:</b>
 * <pre>{@code
 * PageResult<User> page = userRepo.query()
 *     .and("active", true)
 *     .orderBy("username")
 *     .getPage(0, 20);
 * 
 * System.out.println("Page " + (page.pageNumber() + 1) + " of " + page.totalPages());
 * System.out.println("Total users: " + page.totalElements());
 * System.out.println("Has next: " + page.hasNext());
 * System.out.println("Has previous: " + page.hasPrevious());
 * 
 * page.content().forEach(user -> System.out.println(user.getUsername()));
 * }</pre>
 * <p>
 * <b>Navigation Example:</b>
 * <pre>{@code
 * if (page.hasNext()) {
 *     PageResult<User> nextPage = userRepo.query()
 *         .and("active", true)
 *         .getPage(page.pageNumber() + 1, page.pageSize());
 * }
 * }</pre>
 * <p>
 * <b>Validation:</b> The compact constructor validates that:
 * <ul>
 *   <li>content is not null</li>
 *   <li>pageNumber is >= 0</li>
 *   <li>pageSize is >= 1</li>
 * </ul>
 *
 * @param <T> the entity type
 * @param content the list of entities in this page (never null)
 * @param totalElements the total number of elements across all pages
 * @param pageNumber the current page number (zero-based)
 * @param pageSize the size of the page
 * @author JEHibernate
 * @since 2.0
 */
public record PageResult<T>(
    List<T> content,
    long totalElements,
    int pageNumber,
    int pageSize
) {
    
    /**
     * Compact constructor with validation.
     * <p>
     * Validates that content is not null, pageNumber is non-negative,
     * and pageSize is positive.
     *
     * @throws IllegalArgumentException if validation fails
     */
    public PageResult {
        if (content == null) {
            throw new IllegalArgumentException("content cannot be null");
        }
        if (pageNumber < 0) {
            throw new IllegalArgumentException("pageNumber must be >= 0");
        }
        if (pageSize < 1) {
            throw new IllegalArgumentException("pageSize must be >= 1");
        }
    }
    
    /**
     * Checks if there is a next page available.
     * <p>
     * Calculates based on current page number, page size, and total elements.
     *
     * @return true if there is a next page, false otherwise
     */
    public boolean hasNext() {
        return (pageNumber + 1L) * pageSize < totalElements;
    }
    
    /**
     * Checks if there is a previous page available.
     *
     * @return true if there is a previous page (pageNumber > 0), false otherwise
     */
    public boolean hasPrevious() {
        return pageNumber > 0;
    }
    
    /**
     * Calculates the total number of pages.
     * <p>
     * Returns 0 if there are no elements, otherwise calculates based on
     * total elements and page size.
     *
     * @return the total number of pages
     */
    public int totalPages() {
        return pageSize == 0 ? 1 : (int) Math.ceil((double) totalElements / pageSize);
    }
    
    /**
     * Checks if this is the first page.
     *
     * @return true if pageNumber is 0, false otherwise
     */
    public boolean isFirst() {
        return pageNumber == 0;
    }
    
    /**
     * Checks if this is the last page.
     *
     * @return true if there is no next page, false otherwise
     */
    public boolean isLast() {
        return !hasNext();
    }
    
    /**
     * Gets the number of elements in this page.
     * <p>
     * This may be less than pageSize for the last page.
     *
     * @return the number of elements in the content list
     */
    public int numberOfElements() {
        return content.size();
    }
    
    /**
     * Checks if this page is empty.
     *
     * @return true if content is empty, false otherwise
     */
    public boolean isEmpty() {
        return content.isEmpty();
    }
}
