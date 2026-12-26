package kz.dlp.notifications;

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
 * The triggers of {@link OutboxJob}, every {@code dl.notifications.tick} of real time. Every channel has a job of its
 * own, so a slow channel does not hold the others (NFR-REL-02). The jobs have no state: what is due is in the database.
 */
@Configuration(proxyBeanMethods = false)
class OutboxScheduling {

    @Bean
    JobDetail emailOutboxJob() {
        return job(Channel.EMAIL);
    }

    @Bean
    JobDetail telegramOutboxJob() {
        return job(Channel.TELEGRAM);
    }

    @Bean
    JobDetail smsOutboxJob() {
        return job(Channel.SMS);
    }

    @Bean
    Trigger emailOutboxTrigger(JobDetail emailOutboxJob, @Value("${dl.notifications.tick:5s}") Duration tick) {
        return every(tick, emailOutboxJob);
    }

    @Bean
    Trigger telegramOutboxTrigger(JobDetail telegramOutboxJob, @Value("${dl.notifications.tick:5s}") Duration tick) {
        return every(tick, telegramOutboxJob);
    }

    @Bean
    Trigger smsOutboxTrigger(JobDetail smsOutboxJob, @Value("${dl.notifications.tick:5s}") Duration tick) {
        return every(tick, smsOutboxJob);
    }

    private static JobDetail job(Channel channel) {
        return JobBuilder.newJob(OutboxJob.class).withIdentity("outbox-" + channel.name().toLowerCase())
                .usingJobData("channel", channel.name()).storeDurably().build();
    }

    private static Trigger every(Duration tick, JobDetail job) {
        return TriggerBuilder.newTrigger().forJob(job).withIdentity(job.getKey().getName())
                .withSchedule(SimpleScheduleBuilder.simpleSchedule().withIntervalInMilliseconds(tick.toMillis())
                        .repeatForever().withMisfireHandlingInstructionNextWithRemainingCount())
                .build();
    }
}
