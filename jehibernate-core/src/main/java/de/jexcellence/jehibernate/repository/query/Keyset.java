package de.jexcellence.jehibernate.repository.query;

import java.io.Serializable;
import java.util.List;

/**
 * Position in a sorted result: the sort values of the last row that was returned, ending with its ID.
 * Obtained from {@link KeysetPage#next()} and passed back to
 * {@link QueryBuilder#getPageAfter(Keyset, int)} on a query with the same sort order.
 *
 * @param values the sort values, in sort order
 * @since 4.3
 */
public record Keyset(List<Object> values) implements Serializable {

    public Keyset {
        values = List.copyOf(values);
    }
}
