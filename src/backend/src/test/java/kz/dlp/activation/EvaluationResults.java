package kz.dlp.activation;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** What a run measured, as table rows in {@code target/evaluation}: the source of the report in docs/verification. */
final class EvaluationResults {

    private final Path file;

    /** A new empty file with this name. */
    EvaluationResults(String name) {
        file = Path.of("target", "evaluation", name);
        try {
            Files.createDirectories(file.getParent());
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    synchronized void row(Object... cells) {
        String line = "| " + String.join(" | ", List.of(cells).stream().map(String::valueOf).toList()) + " |\n";
        try {
            Files.writeString(file, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
