package de.jexcellence.jehibernate.tenant;

import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/** Runs each task under the tenant bound at submission; see {@link TenantContext#propagating}. */
final class TenantPropagatingExecutor extends AbstractExecutorService {

    private final ExecutorService delegate;

    TenantPropagatingExecutor(ExecutorService delegate) {
        this.delegate = delegate;
    }

    @Override
    public void execute(Runnable command) {
        String tenantId = TenantContext.currentOrNull();
        if (tenantId == null) {
            delegate.execute(command);
            return;
        }
        delegate.execute(() -> {
            try (var ignored = TenantContext.open(tenantId)) {
                command.run();
            }
        });
    }

    @Override
    public void shutdown() {
        delegate.shutdown();
    }

    @Override
    public List<Runnable> shutdownNow() {
        return delegate.shutdownNow();
    }

    @Override
    public boolean isShutdown() {
        return delegate.isShutdown();
    }

    @Override
    public boolean isTerminated() {
        return delegate.isTerminated();
    }

    @Override
    public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        return delegate.awaitTermination(timeout, unit);
    }
}
