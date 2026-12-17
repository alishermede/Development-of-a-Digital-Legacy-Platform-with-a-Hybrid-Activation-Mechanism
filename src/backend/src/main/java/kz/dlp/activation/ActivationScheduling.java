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
 * The trigger of {@link DueEventsJob}: every {@code dl.activation.tick} of real time (1 second by default, so the demo
 * at 1 day = 10 seconds stays on time). The job has no state of its own: the events and their single processing live
 * in {@code activation_process}, so Quartz keeps its job in memory (ADR 0006).
 */
@Configuration(proxyBeanMethods = false)
class ActivationScheduling {

    @Bean
    JobDetail dueEventsJob() {
        return JobBuilder.newJob(DueEventsJob.class).withIdentity("due-events").storeDurably().build();
    }

    @Bean
    Trigger dueEventsTrigger(JobDetail dueEventsJob, @Value("${dl.activation.tick:1s}") Duration tick) {
        return TriggerBuilder.newTrigger().forJob(dueEventsJob).withIdentity("due-events")
                .withSchedule(SimpleScheduleBuilder.simpleSchedule().withIntervalInMilliseconds(tick.toMillis())
                        .repeatForever().withMisfireHandlingInstructionNextWithRemainingCount())
                .build();
    }
}
