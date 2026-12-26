package kz.dlp.activation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import kz.dlp.ClockedTestConfiguration;
import kz.dlp.TestOwners;
import kz.dlp.TestcontainersConfiguration;
import kz.dlp.shared.clock.MutableSecurityClock;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;

/** The job for waiting messages runs by itself; the other tests call it, so this one checks its wiring. */
@SpringBootTest(properties = {"spring.quartz.auto-startup=true", "dl.activation.share-requests-tick=100ms"})
@Import({TestcontainersConfiguration.class, ClockedTestConfiguration.class})
// The running job must not outlive this class in the cache of test contexts: it would send the messages of others.
@DirtiesContext
class ShareRequestsJobTests {

    @Autowired
    MutableSecurityClock clock;

    @Autowired
    JdbcClient jdbc;

    @Test
    void theJobSendsTheNoticeOfAReportNobodyWasToldOf() throws InterruptedException {
        UUID owner = TestOwners.create(jdbc, clock.now()).id();
        UUID person = UUID.randomUUID();
        UUID capsule = UUID.randomUUID();
        OffsetDateTime now = clock.now().atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                insert into person (id, owner_id, trusted_person, recipient, invitation, invitation_expires_at,
                                    created_at)
                values (?, ?, false, true, 'DECLINED', ?, ?)""").params(person, owner, now, now).update();
        jdbc.sql("""
                insert into capsule (id, owner_id, encrypted_title, owner_wrapped_key, key_version,
                                     release_delay_days, created_at, updated_at)
                values (?, ?, ?, ?, 1, 0, ?, ?)""")
                .params(capsule, owner, TestOwners.bytes(40), TestOwners.bytes(40), now, now).update();
        jdbc.sql("""
                insert into released_capsule (capsule_id, owner_id, activation_id, available_at, notified)
                values (?, ?, ?, ?, true)""").params(capsule, owner, UUID.randomUUID(), now).update();
        jdbc.sql("insert into released_recipient (capsule_id, person_id) values (?, ?)").params(capsule, person)
                .update();
        jdbc.sql("insert into share_report (capsule_id, recipient_id, reported_at) values (?, ?, ?)")
                .params(capsule, person, now).update();
        boolean sent = false;
        for (int attempt = 0; attempt < 100 && !sent; attempt++) {
            Thread.sleep(100);
            sent = jdbc.sql("select exists (select 1 from audit_event where owner_id = ? and type = 'NOTICE_SENT')")
                    .param(owner).query(Boolean.class).single();
        }
        assertThat(sent).isTrue();
    }

    @Test
    void theJobTellsTheOwnerOfAConfirmationNobodyWasToldOf() throws InterruptedException {
        UUID owner = TestOwners.create(jdbc, clock.now()).id();
        UUID person = UUID.randomUUID();
        UUID activation = UUID.randomUUID();
        OffsetDateTime now = clock.now().atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                insert into person (id, owner_id, trusted_person, recipient, invitation, invitation_expires_at,
                                    created_at)
                values (?, ?, true, false, 'DECLINED', ?, ?)""").params(person, owner, now, now).update();
        jdbc.sql("""
                insert into activation_process (owner_id, state, activation_id, updated_at)
                values (?, 'AWAITING_CONFIRMATION', ?, ?)""").params(owner, activation, now).update();
        jdbc.sql("""
                insert into confirmation (owner_id, activation_id, person_id, issued_at, signature, received_at, counted)
                values (?, ?, ?, '', ?, ?, true)""")
                .params(owner, activation, person, TestOwners.bytes(64), now).update();
        boolean sent = false;
        for (int attempt = 0; attempt < 100 && !sent; attempt++) {
            Thread.sleep(100);
            sent = jdbc.sql("select exists (select 1 from audit_event where owner_id = ? and type = 'NOTICE_SENT')")
                    .param(owner).query(Boolean.class).single();
        }
        assertThat(sent).isTrue();
    }
}
