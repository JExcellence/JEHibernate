package de.jexcellence.jehibernate.transaction;

import de.jexcellence.jehibernate.exception.OptimisticLockRetryException;
import jakarta.persistence.OptimisticLockException;
import org.hibernate.StaleStateException;
import org.hibernate.exception.LockAcquisitionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Utility class for handling optimistic locking conflicts with automatic retry logic.
 * <p>
 * This class provides methods to execute operations that may encounter optimistic lock
 * exceptions, automatically retrying until success or until the maximum number of retries is
 * reached. The wait doubles with every retry and is randomised, so that competing writers do not
 * collide again in lockstep.
 * <p>
 * Handles exceptions that Hibernate wraps around optimistic lock failures, including:
 * <ul>
 *   <li>{@link OptimisticLockException} (Jakarta Persistence)</li>
 *   <li>{@code StaleObjectStateException} (Hibernate)</li>
 *   <li>{@code StaleStateException} (Hibernate)</li>
 *   <li>{@code LockAcquisitionException} (Hibernate — deadlock detection, optional)</li>
 * </ul>
 *
 * <h2>Usage Example:</h2>
 * <pre>{@code
 * // Using default retry settings (3 retries, 100ms backoff)
 * User updatedUser = OptimisticLockRetry.execute(() -> {
 *     User user = userRepository.findById(userId).orElseThrow();
 *     user.incrementLoginCount();
 *     return userRepository.save(user);
 * });
 *
 * // Using custom retry settings with deadlock retry
 * Order order = OptimisticLockRetry.execute(
 *     () -> updateOrderStatus(orderId, newStatus),
 *     5,
 *     Duration.ofMillis(200),
 *     true  // also retry on deadlocks
 * );
 *
 * // Void operation
 * OptimisticLockRetry.executeVoid(() -> {
 *     User user = userRepository.findByIdOrThrow(userId);
 *     user.setEmail("new@example.com");
 *     userRepository.save(user);
 * });
 * }</pre>
 *
 * @since 1.0
 * @see OptimisticLockRetryException
 */
public final class OptimisticLockRetry {

    private static final Logger LOGGER = LoggerFactory.getLogger(OptimisticLockRetry.class);
    private static final int DEFAULT_MAX_RETRIES = 3;
    private static final Duration DEFAULT_BACKOFF = Duration.ofMillis(100);
    private static final int MAX_BACKOFF_DOUBLINGS = 10;

    private OptimisticLockRetry() {
    }

    /**
     * Executes an operation with automatic retry on optimistic lock conflicts.
     *
     * @param <T>           the return type of the operation
     * @param operation     the operation to execute
     * @param maxRetries    how often to retry after the first attempt fails; {@code 0} disables retrying
     * @param backoff       the initial backoff, doubled for every further retry
     * @param retryDeadlock whether to also retry on deadlock/lock acquisition failures
     * @return the result of the operation
     * @throws OptimisticLockRetryException if all retry attempts are exhausted
     */
    public static <T> T execute(Supplier<T> operation, int maxRetries, Duration backoff, boolean retryDeadlock) {
        int retries = 0;
        while (true) {
            try {
                return operation.get();
            } catch (RuntimeException e) {
                Throwable conflict = findConflict(e, retryDeadlock);
                if (conflict == null) {
                    throw e;
                }
                String conflictType = conflict.getClass().getSimpleName();
                if (retries >= maxRetries) {
                    throw new OptimisticLockRetryException(
                        "Failed after " + retries + " retries due to: " + conflictType, e
                    );
                }
                retries++;
                long waitMillis = backoffMillis(backoff, retries);
                LOGGER.debug("{} detected (retry {}/{}), backing off {}ms",
                    conflictType, retries, maxRetries, waitMillis);
                sleep(waitMillis);
            }
        }
    }

    /**
     * Executes an operation with automatic retry on optimistic lock conflicts.
     *
     * @param <T>        the return type of the operation
     * @param operation  the operation to execute
     * @param maxRetries how often to retry after the first attempt fails; {@code 0} disables retrying
     * @param backoff    the initial backoff, doubled for every further retry
     * @return the result of the operation
     * @throws OptimisticLockRetryException if all retry attempts are exhausted
     */
    public static <T> T execute(Supplier<T> operation, int maxRetries, Duration backoff) {
        return execute(operation, maxRetries, backoff, false);
    }

    /**
     * Executes an operation with default retry settings (3 retries, 100ms backoff).
     *
     * @param <T>       the return type of the operation
     * @param operation the operation to execute
     * @return the result of the operation
     * @throws OptimisticLockRetryException if all retry attempts are exhausted
     */
    public static <T> T execute(Supplier<T> operation) {
        return execute(operation, DEFAULT_MAX_RETRIES, DEFAULT_BACKOFF, false);
    }

    /**
     * Executes a void operation with automatic retry on optimistic lock conflicts.
     *
     * @param operation the operation to execute
     * @throws OptimisticLockRetryException if all retry attempts are exhausted
     */
    public static void executeVoid(Runnable operation) {
        execute(() -> {
            operation.run();
            return null;
        });
    }

    /**
     * Executes a void operation with custom retry settings.
     *
     * @param operation     the operation to execute
     * @param maxRetries    the maximum number of retry attempts
     * @param backoff       the initial backoff duration
     * @param retryDeadlock whether to also retry on deadlock failures
     * @throws OptimisticLockRetryException if all retry attempts are exhausted
     */
    public static void executeVoid(Runnable operation, int maxRetries, Duration backoff, boolean retryDeadlock) {
        execute(() -> {
            operation.run();
            return null;
        }, maxRetries, backoff, retryDeadlock);
    }

    /**
     * Returns the first optimistic-lock (or, if requested, deadlock) conflict in the cause chain, or
     * {@code null} if the failure has another reason and must not be retried.
     */
    private static Throwable findConflict(Throwable throwable, boolean includeDeadlock) {
        for (Throwable current = throwable; current != null; current = current.getCause()) {
            if (current instanceof OptimisticLockException
                || current instanceof StaleStateException
                || (includeDeadlock && current instanceof LockAcquisitionException)) {
                return current;
            }
        }
        return null;
    }

    /** Exponential backoff with jitter: between 50% and 100% of {@code backoff * 2^(retry - 1)}. */
    private static long backoffMillis(Duration backoff, int retry) {
        long ceiling = backoff.toMillis() << Math.min(retry - 1, MAX_BACKOFF_DOUBLINGS);
        return ThreadLocalRandom.current().nextLong(ceiling / 2, ceiling + 1);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OptimisticLockRetryException("Interrupted during retry backoff", e);
        }
    }
}
