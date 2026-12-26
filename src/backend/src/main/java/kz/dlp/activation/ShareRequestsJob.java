package kz.dlp.activation;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.quartz.QuartzJobBean;

/**
 * Sends the messages about reported shares that are still waiting ({@link InvalidShares#sendWaiting}). Public for
 * Quartz only.
 */
@DisallowConcurrentExecution
public class ShareRequestsJob extends QuartzJobBean {

    private InvalidShares invalidShares;

    @Autowired
    public void setInvalidShares(InvalidShares invalidShares) {
        this.invalidShares = invalidShares;
    }

    @Override
    protected void executeInternal(JobExecutionContext context) {
        invalidShares.sendWaiting();
    }
}
