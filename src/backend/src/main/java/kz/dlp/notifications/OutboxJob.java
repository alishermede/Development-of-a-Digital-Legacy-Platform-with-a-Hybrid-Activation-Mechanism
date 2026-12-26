package kz.dlp.notifications;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.quartz.QuartzJobBean;

/** Sends what is due on one channel. Quartz creates it, one job per channel; public for Quartz only. */
@DisallowConcurrentExecution
public class OutboxJob extends QuartzJobBean {

    private Outbox outbox;

    @Autowired
    public void setOutbox(Outbox outbox) {
        this.outbox = outbox;
    }

    @Override
    protected void executeInternal(JobExecutionContext context) {
        outbox.sendDue(Channel.valueOf(context.getMergedJobDataMap().getString("channel")));
    }
}
