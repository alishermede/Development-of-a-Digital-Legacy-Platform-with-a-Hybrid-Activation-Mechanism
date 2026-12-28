package kz.dlp.activation;

import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.quartz.JobExecutionContext;

class ShareRequestsJobOrderTests {

    /** A message in the queue makes a list read later empty, so both are read first. */
    @Test
    void bothListsAreReadBeforeAnythingIsQueued() {
        ConfirmationNotices confirmations = mock();
        InvalidShares shares = mock();
        Runnable queueConfirmations = mock();
        Runnable queueShares = mock();
        when(confirmations.waiting()).thenReturn(queueConfirmations);
        when(shares.waiting()).thenReturn(queueShares);
        ShareRequestsJob job = new ShareRequestsJob();
        job.setConfirmationNotices(confirmations);
        job.setInvalidShares(shares);

        job.executeInternal(mock(JobExecutionContext.class));

        InOrder order = inOrder(confirmations, shares, queueConfirmations, queueShares);
        order.verify(confirmations).waiting();
        order.verify(shares).waiting();
        order.verify(queueConfirmations).run();
        order.verify(queueShares).run();
    }
}
