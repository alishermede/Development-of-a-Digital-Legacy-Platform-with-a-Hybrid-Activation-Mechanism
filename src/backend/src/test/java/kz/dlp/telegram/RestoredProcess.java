package kz.dlp.telegram;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A restore from a backup for one owner: the process and its messages are copied, something happens, and the copy comes
 * back with the real script of a restore. Views limit the script to this owner, because other test classes use the same
 * database.
 */
final class RestoredProcess {

    private RestoredProcess() {
    }

    static void after(DataSource dataSource, UUID owner, Runnable lost) throws IOException {
        String script = Files.readString(Path.of("../../deploy/backup/after-restore.sql"));
        JdbcTemplate database = new JdbcTemplate(dataSource);
        String mine = " where owner_id = '" + owner + "'";
        Map<String, String> rows = new LinkedHashMap<>();
        List.of("activation_process", "confirmation", "confirmation_share", "confirmation_request", "delivery")
                .forEach(table -> rows.put(table, mine));
        rows.put("delivery_attempt", " where delivery_id in (select id from public.delivery" + mine + ")");
        List<String> tables = List.copyOf(rows.keySet());
        database.execute("create schema restored");
        try {
            tables.forEach(table -> database.execute(
                    "create table restored.copy_" + table + " as select * from " + table + rows.get(table)));
            lost.run();
            StringBuilder restore = new StringBuilder("begin;");
            tables.reversed().forEach(table -> restore.append("delete from " + table + rows.get(table) + ";"));
            tables.forEach(table -> restore.append(
                    "insert into " + table + " select * from restored.copy_" + table + ";"));
            List.of("activation_process", "delivery", "delivery_attempt").forEach(table -> restore.append(
                    "create view restored." + table + " as select * from public." + table + rows.get(table) + ";"));
            database.execute(restore + "set local search_path = restored, public;" + script + "commit;");
        } finally {
            database.execute("drop schema restored cascade");
        }
    }
}
