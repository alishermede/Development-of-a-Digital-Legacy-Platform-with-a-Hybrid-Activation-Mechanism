package kz.dlp.activation;

import java.time.Duration;
import org.quartz.JobBuilder;
import org.quartz.JobDetail;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The triggers of {@link DueEventsJob}, every {@code dl.activation.tick} of real time (1 second by default, so the demo
 * at 1 day = 10 seconds stays on time), and of {@link ShareRequestsJob}, every
 * {@code dl.activation.share-requests-tick}. The jobs have no state of their own: what is due and that it is done once
 * live in the database, so Quartz keeps its jobs in memory (ADR 0006).
 */
@Configuration(proxyBeanMethods = false)
class ActivationScheduling {

    @Bean
    JobDetail dueEventsJob() {
        return JobBuilder.newJob(DueEventsJob.class).withIdentity("due-events").storeDurably().build();
    }

    @Bean
    Trigger dueEventsTrigger(JobDetail dueEventsJob, @Value("${dl.activation.tick:1s}") Duration tick) {
        return every(tick, dueEventsJob, "due-events");
    }

    @Bean
    JobDetail shareRequestsJob() {
        return JobBuilder.newJob(ShareRequestsJob.class).withIdentity("share-requests").storeDurably().build();
    }

    @Bean
    Trigger shareRequestsTrigger(JobDetail shareRequestsJob,
            @Value("${dl.activation.share-requests-tick:1m}") Duration tick) {
        return every(tick, shareRequestsJob, "share-requests");
    }

    private static Trigger every(Duration tick, JobDetail job, String name) {
        return TriggerBuilder.newTrigger().forJob(job).withIdentity(name)
                .withSchedule(SimpleScheduleBuilder.simpleSchedule().withIntervalInMilliseconds(tick.toMillis())
                        .repeatForever().withMisfireHandlingInstructionNextWithRemainingCount())
                .build();
    }
}
