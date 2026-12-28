package kz.dlp.activation;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.quartz.QuartzJobBean;

/**
 * The Quartz job of the activation (section 5.4b, ADR 0003): processes the events whose business time has come. Before
 * them it looks whether it was stopped for a while ({@link Uptime}). Quartz creates it and Spring calls the setters; it is
 * public for Quartz only.
 */
@DisallowConcurrentExecution
public class DueEventsJob extends QuartzJobBean {

    private DueEvents dueEvents;
    private Uptime uptime;

    @Autowired
    public void setDueEvents(DueEvents dueEvents) {
        this.dueEvents = dueEvents;
    }

    @Autowired
    public void setUptime(Uptime uptime) {
        this.uptime = uptime;
    }

    @Override
    protected void executeInternal(JobExecutionContext context) {
        // When this fails, for example without a database, no event may run: it would not know of the outage.
        uptime.resume();
        dueEvents.processDue();
        uptime.beat();
    }
}
