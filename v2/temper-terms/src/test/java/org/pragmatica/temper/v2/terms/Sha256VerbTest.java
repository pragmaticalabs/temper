package org.pragmatica.temper.v2.terms;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/// C-WP9-TERMS: the `sha256` verb prints the sha-256 of the terms file as 64 lowercase hex characters and a newline. It is the
/// ONLY agent-side terms hasher. E1: an absent or unreadable terms file is a refusal (nonzero exit, a reason on stderr, nothing on
/// stdout), never a default and never the digest of nothing. Marked guess: it hashes the bytes on disk and does not parse them,
/// so a malformed file still has a hash (only a file that cannot be read is refused).
class Sha256VerbTest {
    private static final String SHA256_OF_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final String SHA256_OF_NOTHING = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static TermsProgram.Outcome sha256Of(Path terms) {
        return TermsProgram.run("sha256", "--terms-file", terms.toString());
    }

    @Test
    void sha256_ofAKnownFile_isTheKnownDigest_oneLowercaseHexLine(@TempDir Path dir) throws IOException {
        var file = dir.resolve("terms");
        Files.write(file, "abc".getBytes(StandardCharsets.UTF_8));

        var outcome = sha256Of(file);

        assertThat(outcome.exit()).as("exit, stderr=" + outcome.stderr()).isZero();
        assertThat(outcome.stdout()).isEqualTo(SHA256_OF_ABC + "\n");
        assertThat(outcome.stdout()).matches("[0-9a-f]{64}\\n");
    }

    @Test
    void sha256_ofTheFixtureFile_isTheDigestOfItsBytes(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);

        assertThat(sha256Of(terms).stdout()).isEqualTo(sha256(Fixtures.CONTROLLER.getBytes(StandardCharsets.UTF_8)) + "\n");
    }

    @Test
    void sha256_changesWithOneByte_andIsTheSameForTheSameBytes(@TempDir Path dir) {
        var first = Fixtures.write(dir, "first", Fixtures.CONTROLLER);
        var same = Fixtures.write(dir, "same", Fixtures.CONTROLLER);
        var changed = Fixtures.write(dir, "changed", Fixtures.replace(Fixtures.CONTROLLER, "memtotal = 67108864000", "memtotal = 67377299456"));

        assertThat(sha256Of(first).stdout()).isEqualTo(sha256Of(same).stdout());
        assertThat(sha256Of(changed).stdout()).isNotEqualTo(sha256Of(first).stdout());
    }

    @Test
    void sha256_hashesTheBytesNotTheParse_soAMalformedFileStillHasAHash(@TempDir Path dir) throws IOException {
        var file = dir.resolve("terms");
        var bytes = new byte[]{'n', 'o', 't', ' ', 't', 'o', 'm', 'l', (byte) 0xff, '\n'};
        Files.write(file, bytes);

        assertThat(sha256Of(file).stdout()).isEqualTo(sha256(bytes) + "\n");
    }

    @Test
    void sha256_ofAnEmptyFile_isTheDigestOfNothing_notARefusal(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", "");

        assertThat(sha256Of(terms).stdout()).isEqualTo(SHA256_OF_NOTHING + "\n");
    }

    @Test
    void sha256_ofAbsentFile_isRefused83TermsAbsent_notADefaultDigest(@TempDir Path dir) {
        Asserts.refused(sha256Of(dir.resolve("absent")), 83, "terms-absent", "sha256 absent");
    }

    @Test
    void sha256_ofASymlinkLoop_isRefused83TermsParse(@TempDir Path dir) throws IOException {
        var loop = dir.resolve("loop");
        Files.createSymbolicLink(loop, loop);

        Asserts.refused(sha256Of(loop), 83, "terms-parse", "sha256 loop");
    }

    @Test
    void sha256_ofADirectory_isRefused83TermsParse(@TempDir Path dir) {
        Asserts.refused(sha256Of(dir), 83, "terms-parse", "sha256 directory");
    }

    @Test
    void sha256_ofAFileWithNoReadPermission_isRefused83TermsParse(@TempDir Path dir) throws IOException {
        var file = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        assumeFalse(file.toFile().setReadable(false) && Files.isReadable(file), "the test user can read a mode-000 file (root)");

        Asserts.refused(sha256Of(file), 83, "terms-parse", "sha256 unreadable");
    }

    @Test
    void sha256_takesNoLiveSeam_andNoWord(@TempDir Path dir) {
        var terms = Fixtures.write(dir, "terms", Fixtures.CONTROLLER);
        var meminfo = Fixtures.write(dir, "meminfo", Fixtures.liveMeminfo());

        Asserts.refused(TermsProgram.run("sha256", "--terms-file", terms.toString(), "--meminfo-file", meminfo.toString()), 83, "usage", "sha256 --meminfo-file");
        Asserts.refused(TermsProgram.run("sha256", "--terms-file", terms.toString(), "extra"), 83, "usage", "sha256 extra");
    }
}
