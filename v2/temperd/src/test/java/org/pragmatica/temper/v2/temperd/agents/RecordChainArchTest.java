package org.pragmatica.temper.v2.temperd.agents;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The enforcer of Invariants W and R (delta-log-laneclose 1.1 and 1.2), over the sources of `temperd`: SQL over `blobs` appears only in
/// `rows/Blobs.java` and SQL over `archives` only in `rows/Archives.java`; `sealed_hash`
/// is written only in `agents/Sealing.java`; `records` is inserted only in `agents/RecordTransaction.java`. Each rule is a text rule over
/// the string constants of the source, a tripwire for the accident of a second reader or writer, not a proof of absence. The instrument
/// check proves each pattern finds the one site that is allowed, so a rule that matches nothing is red.
class RecordChainArchTest {
    private static final Path MAIN = Path.of("src/main/java/org/pragmatica/temper/v2/temperd");
    private static final String BLOBS = "rows/Blobs.java";
    private static final String ARCHIVES = "rows/Archives.java";
    private static final String SEALING = "agents/Sealing.java";
    private static final String RECORD_TRANSACTION = "agents/RecordTransaction.java";
    private static final Pattern SQL_OVER_BLOBS = Pattern.compile("(?i)\"[^\"]*\\b(from|into|update|join)\\s+blobs\\b");
    private static final Pattern SQL_OVER_ARCHIVES = Pattern.compile("(?i)\"[^\"]*\\b(from|into|update|join)\\s+archives\\b");
    private static final Pattern WRITES_SEALED_HASH = Pattern.compile("(?i)\"[^\"]*\\bset\\s+sealed_hash\\b");
    private static final Pattern INSERTS_RECORDS = Pattern.compile("(?i)\"[^\"]*\\binsert\\s+into\\s+records\\b");

    @Test
    void sqlOverBlobs_isOnlyInBlobs() throws IOException {
        assertThat(sitesOf(SQL_OVER_BLOBS)).containsExactly(BLOBS);
    }

    @Test
    void sqlOverArchives_isOnlyInArchives() throws IOException {
        assertThat(sitesOf(SQL_OVER_ARCHIVES)).containsExactly(ARCHIVES);
    }

    @Test
    void sealedHashIsWrittenOnlyBySealing() throws IOException {
        assertThat(sitesOf(WRITES_SEALED_HASH)).containsExactly(SEALING);
    }

    @Test
    void recordsAreInsertedOnlyByTheIngestTransaction() throws IOException {
        assertThat(sitesOf(INSERTS_RECORDS)).containsExactly(RECORD_TRANSACTION);
    }

    private static List<String> sitesOf(Pattern pattern) throws IOException {
        try (var files = Files.walk(MAIN)) {
            return files.filter(file -> file.toString().endsWith(".java"))
                        .filter(file -> read(file).lines().anyMatch(line -> pattern.matcher(line).find()))
                        .map(file -> MAIN.relativize(file).toString())
                        .sorted()
                        .toList();
        }
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
