package kz.dlp.notifications;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Sends messages after the transaction that caused them, on a few threads of its own: a slow Telegram, SMS gateway or
 * mail server then holds no lock, no database connection and no request. The queue is bounded and lives in memory. A
 * message that finds it full, or that a restart cuts off, is not sent; a caller whose message must not be lost keeps
 * what is due in the database and offers it again.
 */
@Component
public class MessageQueue implements SmartLifecycle {

    static final int THREADS = 4;
    static final int CAPACITY = 200;
    /** At a stop the messages in the queue get this long; Docker kills a container after 10 seconds. */
    private static final int STOP_SECONDS = 8;

    private static final Logger LOG = LoggerFactory.getLogger(MessageQueue.class);

    private final AtomicInteger pending = new AtomicInteger();
    private volatile ThreadPoolExecutor executor = executor();

    /** Queues the sending when the current transaction commits, or at once without one; it is dropped on a rollback. */
    public void sendAfterCommit(Runnable send) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            offer(send);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                offer(send);
            }
        });
    }

    /** Messages queued or being sent now. */
    public int pending() {
        return pending.get();
    }

    private void offer(Runnable send) {
        pending.incrementAndGet();
        try {
            executor.execute(() -> run(send));
        } catch (RejectedExecutionException full) {
            pending.decrementAndGet();
            LOG.error("A message was not sent: the queue is full or stopped");
        }
    }

    private void run(Runnable send) {
        try {
            send.run();
        } catch (RuntimeException failed) {
            // No value of the message goes into the log (NFR-SEC-07).
            LOG.error("A message was not sent: {}", failed.getClass().getName());
        } finally {
            pending.decrementAndGet();
        }
    }

    private static ThreadPoolExecutor executor() {
        AtomicInteger number = new AtomicInteger();
        ThreadPoolExecutor executor = new ThreadPoolExecutor(THREADS, THREADS, 30, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(CAPACITY),
                task -> new Thread(task, "messages-" + number.incrementAndGet()));
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    @Override
    public void start() {
        if (executor.isShutdown()) {
            executor = executor();
        }
    }

    /** Stops after the web server and the jobs, which have higher phases, and before the database pool closes. */
    @Override
    public void stop() {
        executor.shutdown();
        try {
            if (executor.awaitTermination(STOP_SECONDS, TimeUnit.SECONDS)) {
                return;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        int left = executor.shutdownNow().size();
        pending.addAndGet(-left);
        LOG.error("The application stopped with {} messages in the queue", left);
    }

    @Override
    public boolean isRunning() {
        return !executor.isShutdown();
    }

    @Override
    public int getPhase() {
        return 0;
    }
}
