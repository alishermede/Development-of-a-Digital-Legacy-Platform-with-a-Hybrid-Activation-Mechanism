package kz.dlp.telegram;

import org.springframework.jdbc.core.simple.JdbcClient;

/** For tests of two transactions at once: waits until they really wait for a lock, instead of hoping for a race. */
final class BlockedSessions {

    private BlockedSessions() {
    }

    /** Waits until this many other sessions of the test database wait for a lock. */
    static void await(JdbcClient jdbc, int count) throws InterruptedException {
        for (int i = 0; i < 300; i++) {
            int blocked = jdbc.sql("""
                    select count(*) from pg_stat_activity
                     where datname = current_database() and pid <> pg_backend_pid() and wait_event_type = 'Lock'""")
                    .query(Integer.class).single();
            if (blocked >= count) {
                return;
            }
            Thread.sleep(50);
        }
        throw new IllegalStateException("Fewer than " + count + " sessions wait for a lock");
    }
}
