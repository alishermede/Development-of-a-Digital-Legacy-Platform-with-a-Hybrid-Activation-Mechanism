package kz.dlp.trust;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.quartz.QuartzJobBean;

/**
 * The periodic work on persons by the real clock. It keeps no state: what is due follows from the rows. Quartz creates
 * it and Spring sets the collaborators; it is public for Quartz only.
 */
@DisallowConcurrentExecution
public class PersonUpkeepJob extends QuartzJobBean {

    private UnansweredInvitations unanswered;

    @Autowired
    public void setUnanswered(UnansweredInvitations unanswered) {
        this.unanswered = unanswered;
    }

    @Override
    protected void executeInternal(JobExecutionContext context) {
        unanswered.erase();
    }
}
