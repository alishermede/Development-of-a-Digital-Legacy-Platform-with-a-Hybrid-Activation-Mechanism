package kz.dlp.trust;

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
 * The trigger of {@link PersonUpkeepJob}: at the start of the application and then every {@code dl.persons.tick} of
 * real time, 1 hour by default. Quartz keeps it in memory, like the job of due events (ADR 0006).
 */
@Configuration(proxyBeanMethods = false)
class PersonUpkeepScheduling {

    @Bean
    JobDetail personUpkeepJob() {
        return JobBuilder.newJob(PersonUpkeepJob.class).withIdentity("person-upkeep").storeDurably().build();
    }

    @Bean
    Trigger personUpkeepTrigger(JobDetail personUpkeepJob, @Value("${dl.persons.tick:1h}") Duration tick) {
        return TriggerBuilder.newTrigger().forJob(personUpkeepJob).withIdentity("person-upkeep")
                .withSchedule(SimpleScheduleBuilder.simpleSchedule().withIntervalInMilliseconds(tick.toMillis())
                        .repeatForever().withMisfireHandlingInstructionNextWithRemainingCount())
                .build();
    }
}
