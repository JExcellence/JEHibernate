package de.jexcellence.jehibernate.repository.query;

import java.util.List;

/**
 * One page of a keyset-paginated query, see {@link QueryBuilder#getPageAfter(Keyset, int)}.
 * Unlike {@link PageResult} it carries no total count, because computing one means visiting every
 * matching row.
 *
 * @param <T>     the entity type
 * @param content the entities in this page
 * @param next    the position to continue from, or {@code null} if this is the last page
 * @since 4.3
 */
public record KeysetPage<T>(List<T> content, Keyset next) {

    /**
     * @return whether another page follows
     */
    public boolean hasNext() {
        return next != null;
    }
}
