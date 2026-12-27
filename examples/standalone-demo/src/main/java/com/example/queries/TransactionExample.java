package com.example.queries;

import com.example.ExampleDatabase;
import com.example.queries.Order.Status;
import de.jexcellence.jehibernate.core.JEHibernate;
import de.jexcellence.jehibernate.transaction.OptimisticLockRetry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

/** Several steps in one transaction, lazy loading and concurrent updates. */
public class TransactionExample {

    private static final Logger LOGGER = LoggerFactory.getLogger(TransactionExample.class);

    public static void main(String[] args) {
        try (var jeHibernate = ExampleDatabase.open(TransactionExample.class)) {
            var products = jeHibernate.repositories().get(ProductRepository.class);
            var customers = jeHibernate.repositories().get(CustomerRepository.class);
            Product pen = products.create(new Product("Pen", 100));
            Customer alice = customers.create(new Customer("Alice"));

            placeOrder(jeHibernate, alice.getId(), pen.getId(), 5);
            LOGGER.info("Stock after one order: {}", products.findByIdOrThrow(pen.getId()).getStock());

            // Lazy collections load while the session is open. Read what you need and return it.
            int orderCount = customers.withReadOnly(session ->
                session.find(Customer.class, alice.getId()).orElseThrow().getOrders().size());
            LOGGER.info("Orders from Alice: {}", orderCount);

            sellConcurrently(products, pen.getId());
            LOGGER.info("Stock after 10 more sales: {}", products.findByIdOrThrow(pen.getId()).getStock());
        }
    }

    /** Commits the new order and the lower stock together, or neither if an exception is thrown. */
    private static void placeOrder(JEHibernate jeHibernate, Long customerId, Long productId, int quantity) {
        jeHibernate.withSessionVoid(session -> {
            Customer customer = session.find(Customer.class, customerId).orElseThrow();
            Product product = session.find(Product.class, productId).orElseThrow();
            // Entities found in the session are saved on commit without calling merge.
            product.takeFromStock(quantity);
            session.persist(new Order(customer, Status.PENDING, 500).withItem(product, quantity));
        });
    }

    /**
     * Ten threads change the same row. Whoever saves an outdated version gets an exception, and the retry
     * runs the whole block again, including the read.
     */
    private static void sellConcurrently(ProductRepository products, Long productId) {
        CompletableFuture<?>[] sales = IntStream.range(0, 10)
            .mapToObj(i -> CompletableFuture.runAsync(() -> OptimisticLockRetry.executeVoid(() -> {
                Product product = products.findByIdOrThrow(productId);
                product.takeFromStock(1);
                products.save(product);
            }, 10, Duration.ofMillis(10), true)))
            .toArray(CompletableFuture[]::new);
        CompletableFuture.allOf(sales).join();
    }
}
