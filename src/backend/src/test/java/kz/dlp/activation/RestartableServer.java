package kz.dlp.activation;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import kz.dlp.Application;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The whole application, started and stopped by a test like a process: a new Spring context each time, on the same
 * database. The clock goes on while it is down, and the recorded channels stay, as Telegram and the phones would.
 */
final class RestartableServer implements AutoCloseable {

    private final MutableSecurityClock clock;
    private final RecordedChannels channels;
    private final boolean quartz;
    private @Nullable ConfigurableApplicationContext context;

    /** With {@code quartz} the periodic job processes due events; without it, only the test does. */
    RestartableServer(MutableSecurityClock clock, boolean quartz) {
        this.clock = clock;
        this.channels = new RecordedChannels(clock);
        this.quartz = quartz;
    }

    EvaluationServer start() {
        var application = new SpringApplication(Application.class, BaselineConfirmations.class);
        application.addInitializers(starting -> {
            // Without the test framework a component scan would also find the test configurations of other tests.
            starting.getBeanFactory().registerSingleton("withoutTestConfigurations", new WithoutTestConfigurations());
            var beans = (GenericApplicationContext) starting;
            beans.registerBean("evaluationClock", MutableSecurityClock.class, () -> clock,
                    definition -> definition.setPrimary(true));
            beans.registerBean("recordedChannels", RecordedChannels.class, () -> channels,
                    definition -> definition.setPrimary(true));
        });
        // Arguments win over the system properties of the build, which switch the job off.
        List<String> arguments = new ArrayList<>(TestcontainersConfiguration.arguments());
        arguments.addAll(List.of("--server.port=0", "--dl.web.origins=https://stand.example.kz",
                "--spring.quartz.auto-startup=" + quartz, "--dl.activation.tick=100ms"));
        context = application.run(arguments.toArray(String[]::new));
        return EvaluationServer.of(context);
    }

    void stop() {
        if (context != null) {
            context.close();
            context = null;
        }
    }

    /**
     * Time passes while the server runs. The clock jumps, and without this the job would take the jump for an outage
     * ({@link Uptime}). The lock keeps a run of the job from seeing the new time without the new heartbeat.
     */
    void passes(Instant until) {
        ConfigurableApplicationContext running = Objects.requireNonNull(context);
        running.getBean(TransactionTemplate.class).executeWithoutResult(status -> {
            running.getBean(ActivationStore.class).lockDueEvents();
            if (until.isAfter(clock.now())) {
                clock.tick(Duration.between(clock.now(), until));
            }
            OffsetDateTime now = OffsetDateTime.ofInstant(clock.now(), ZoneOffset.UTC);
            running.getBean(JdbcClient.class).sql("""
                    insert into job_heartbeat (real_at, business_at) values (?, ?)
                    on conflict (id) do update set real_at = excluded.real_at, business_at = excluded.business_at""")
                    .params(now, now).update();
        });
    }

    Uptime uptime() {
        return Objects.requireNonNull(context).getBean(Uptime.class);
    }

    @Override
    public void close() {
        stop();
    }

    private static final class WithoutTestConfigurations extends TypeExcludeFilter {

        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) {
            return reader.getAnnotationMetadata().isAnnotated(TestConfiguration.class.getName());
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof WithoutTestConfigurations;
        }

        @Override
        public int hashCode() {
            return WithoutTestConfigurations.class.hashCode();
        }
    }
}
