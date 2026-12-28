package kz.dlp.activation;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.quartz.QuartzJobBean;

/**
 * The Quartz job of the activation (section 5.4b, ADR 0003): processes the events whose business time has come. Quartz
 * creates it and Spring sets {@link #setDueEvents}; it is public for Quartz only.
 */
@DisallowConcurrentExecution
public class DueEventsJob extends QuartzJobBean {

    private DueEvents dueEvents;

    @Autowired
    public void setDueEvents(DueEvents dueEvents) {
        this.dueEvents = dueEvents;
    }

    @Override
    protected void executeInternal(JobExecutionContext context) {
        dueEvents.processDue();
    }
}
