package kz.dlp.notifications;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class MessageQueueTests {

    private final MessageQueue queue = new MessageQueue();
    private final AtomicInteger sent = new AtomicInteger();

    @Test
    void aFullQueueRefusesInsteadOfGrowingOrBlockingAndLaterMessagesGoAgain() throws Exception {
        CountDownLatch slow = new CountDownLatch(1);
        int fits = MessageQueue.THREADS + MessageQueue.CAPACITY;
        for (int i = 0; i < fits + 5; i++) {
            queue.sendAfterCommit(() -> {
                await(slow);
                sent.incrementAndGet();
            });
        }
        assertThat(queue.pending()).isEqualTo(fits);
        slow.countDown();
        idle();
        assertThat(sent).hasValue(fits);
        queue.sendAfterCommit(sent::incrementAndGet);
        idle();
        assertThat(sent).hasValue(fits + 1);
    }

    @Test
    void aFailedMessageDoesNotStopTheNext() throws Exception {
        for (int i = 0; i < 2 * MessageQueue.THREADS; i++) {
            queue.sendAfterCommit(() -> {
                throw new IllegalStateException("not for the log");
            });
        }
        queue.sendAfterCommit(sent::incrementAndGet);
        idle();
        assertThat(sent).hasValue(1);
    }

    @Test
    void aMessageGoesOnlyAfterTheCommitAndNeverAfterARollback() throws Exception {
        TransactionTemplate transaction = new TransactionTemplate(new NoDatabase());
        transaction.executeWithoutResult(status -> {
            queue.sendAfterCommit(sent::incrementAndGet);
            assertThat(queue.pending()).as("before the commit").isZero();
        });
        idle();
        assertThat(sent).hasValue(1);
        transaction.executeWithoutResult(status -> {
            queue.sendAfterCommit(sent::incrementAndGet);
            status.setRollbackOnly();
        });
        idle();
        assertThat(sent).hasValue(1);
    }

    @Test
    void aStopSendsWhatIsQueuedAndAStartWorksAgain() throws Exception {
        for (int i = 0; i < 50; i++) {
            queue.sendAfterCommit(sent::incrementAndGet);
        }
        queue.stop();
        assertThat(sent).hasValue(50);
        assertThat(queue.isRunning()).isFalse();
        queue.sendAfterCommit(sent::incrementAndGet);
        assertThat(queue.pending()).as("refused, not kept").isZero();
        queue.start();
        queue.sendAfterCommit(sent::incrementAndGet);
        idle();
        assertThat(sent).hasValue(51);
    }

    private void idle() throws InterruptedException {
        for (int i = 0; i < 500 && queue.pending() > 0; i++) {
            Thread.sleep(10);
        }
        assertThat(queue.pending()).isZero();
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    private static final class NoDatabase extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
