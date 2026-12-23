package kz.dlp.activation;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.quartz.QuartzJobBean;

/**
 * Sends the messages that are still waiting: to the owner about confirmations ({@link ConfirmationNotices#sendWaiting}),
 * and about reported shares ({@link InvalidShares#sendWaiting}). Public for Quartz only.
 */
@DisallowConcurrentExecution
public class ShareRequestsJob extends QuartzJobBean {

    private ConfirmationNotices confirmationNotices;
    private InvalidShares invalidShares;

    @Autowired
    public void setConfirmationNotices(ConfirmationNotices confirmationNotices) {
        this.confirmationNotices = confirmationNotices;
    }

    @Autowired
    public void setInvalidShares(InvalidShares invalidShares) {
        this.invalidShares = invalidShares;
    }

    @Override
    protected void executeInternal(JobExecutionContext context) {
        // First: it is about stopping the process in time. The other waits a minute when this one has work.
        confirmationNotices.sendWaiting();
        invalidShares.sendWaiting();
    }
}
