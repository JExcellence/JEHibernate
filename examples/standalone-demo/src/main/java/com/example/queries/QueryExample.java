package com.example.queries;

import com.example.ExampleDatabase;
import com.example.queries.Order.Status;
import de.jexcellence.jehibernate.repository.query.Keyset;
import de.jexcellence.jehibernate.repository.query.KeysetPage;
import de.jexcellence.jehibernate.repository.query.PageResult;
import de.jexcellence.jehibernate.repository.query.Specification;
import de.jexcellence.jehibernate.repository.query.Specifications;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.stream.IntStream;

/** Filters, specifications, paging, projections and fetch joins. */
public class QueryExample {

    private static final Logger LOGGER = LoggerFactory.getLogger(QueryExample.class);
    private static final String STATUS = "status";
    private static final String TOTAL = "totalCents";

    /** The columns an order list needs. */
    public record OrderSummary(Long id, String customer, long totalCents) {
    }

    public static void main(String[] args) {
        try (var jeHibernate = ExampleDatabase.open(QueryExample.class)) {
            var registry = jeHibernate.repositories();
            var orders = registry.get(OrderRepository.class);
            insertOrders(registry.get(CustomerRepository.class), registry.get(ProductRepository.class), orders);

            filter(orders);
            combineSpecifications(orders);
            showPage(orders);
            readSelectedColumns(orders);
            loadAssociations(orders);
            processAll(orders);
        }
    }

    private static void insertOrders(CustomerRepository customers, ProductRepository products, OrderRepository orders) {
        Customer alice = customers.create(new Customer("Alice"));
        Customer bob = customers.create(new Customer("Bob"));
        Product pen = products.create(new Product("Pen", 100));

        orders.createAll(IntStream.rangeClosed(1, 25)
            .mapToObj(i -> new Order(i % 2 == 0 ? alice : bob, i % 5 == 0 ? Status.PENDING : Status.COMPLETED, i * 100L)
                .withItem(pen, i))
            .toList());
    }

    private static void filter(OrderRepository orders) {
        List<Order> open = orders.query()
            .and(STATUS, Status.PENDING)
            .greaterThan(TOTAL, 1_000L)
            .orderByDesc(TOTAL)
            .list();
        LOGGER.info("Pending orders over 10.00: {}", open.size());

        // Dotted paths reach into associations.
        long fromAlice = orders.query().and("customer.name", "Alice").count();
        LOGGER.info("Orders from Alice: {}", fromAlice);
    }

    /** Specifications are conditions you can name, combine and reuse. */
    private static void combineSpecifications(OrderRepository orders) {
        Specification<Order> completed = Specifications.equalTo(STATUS, Status.COMPLETED);
        Specification<Order> large = Specifications.greaterThanOrEqual(TOTAL, 2_000L);

        LOGGER.info("Large completed orders: {}", orders.count(completed.and(large)));
        LOGGER.info("Any large order: {}", orders.existsBy(large));
    }

    /** {@code getPage} knows the total, which suits a page of results shown to a user. */
    private static void showPage(OrderRepository orders) {
        PageResult<Order> page = orders.query().orderByDesc(TOTAL).getPage(0, 10);
        LOGGER.info("Page {} of {}, {} orders in total",
            page.pageNumber() + 1, page.totalPages(), page.totalElements());
    }

    /** Reads three columns into a record instead of loading whole entities. */
    private static void readSelectedColumns(OrderRepository orders) {
        List<OrderSummary> largest = orders.query()
            .orderByDesc(TOTAL)
            .limit(3)
            .listAs(OrderSummary.class, "id", "customer.name", TOTAL);
        LOGGER.info("Largest orders: {}", largest);

        List<Long> totals = orders.query().and(STATUS, Status.PENDING).orderBy(TOTAL).listValues(TOTAL, Long.class);
        LOGGER.info("Totals of the pending orders: {}", totals);
    }

    /** Loads customer, items and products in one query. Without the joins, reading them here would fail. */
    private static void loadAssociations(OrderRepository orders) {
        Order order = orders.query()
            .fetch("customer")
            .fetchLeft("items.product")
            .orderByDesc(TOTAL)
            .first()
            .orElseThrow();
        OrderItem item = order.getItems().get(0);
        LOGGER.info("{} ordered {} x {}",
            order.getCustomer().getName(), item.getQuantity(), item.getProduct().getName());
    }

    /** {@code getPageAfter} continues from the last row, so late pages are as fast as the first one. */
    private static void processAll(OrderRepository orders) {
        long sum = 0;
        int pages = 0;
        Keyset position = null;
        do {
            KeysetPage<Order> page = orders.query().orderBy(TOTAL).getPageAfter(position, 10);
            sum += page.content().stream().mapToLong(Order::getTotalCents).sum();
            pages++;
            position = page.next();
        } while (position != null);
        LOGGER.info("Total of all orders: {} cents, read in {} pages", sum, pages);
    }
}
