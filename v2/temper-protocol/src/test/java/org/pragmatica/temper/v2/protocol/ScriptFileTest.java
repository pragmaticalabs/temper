package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Cause;
import org.pragmatica.temper.v2.protocol.spec.ScriptFile;
import org.pragmatica.temper.v2.protocol.spec.ScriptFile.Unusable;
import org.pragmatica.temper.v2.protocol.spec.SpecError.Malformed;

import static org.assertj.core.api.Assertions.assertThat;

/// #550: the one rule for the file a `script` ticket runs, as the CLI and the agent both read it: a path written one way only, and a regular file of the commit
/// by git's own listing. The listings are `git ls-tree -z` output, with its NUL ends.
class ScriptFileTest {
    private static final String OBJECT = "9b79b20d6c6a6327b729e8395146a3d98f5ca1af";
    private static final String PATH = "ops/check.sh";

    private static String entry(String mode, String type, String path) {
        return mode + " " + type + " " + OBJECT + "\t" + path + "\0";
    }

    private static Cause failure(String printed) {
        return ScriptFile.listing(PATH, printed).fold(cause -> cause, path -> {
            throw new AssertionError("listed as a script: " + path);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"x.sh", "ops/check.sh", "v2/ops-tests/run", ".github/run.sh", "a/..b/c", "a/-b", "$(x)", "a;b", "*.sh"})
    void aRelativePathOfPlainSegments_isAPath(String path) {
        assertThat(ScriptFile.path(path).unwrap()).isEqualTo(path);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "/etc/passwd", "./x.sh", "../x.sh", "ops/../x.sh", "ops/./x.sh", "ops//x.sh", "ops/", "..", ".", "-x.sh", "a b.sh", "a\tb.sh", "a\nb.sh", "a\u0000b.sh"})
    void anyOtherPath_isMalformed_namingThePath(String path) {
        ScriptFile.path(path)
                  .onSuccess(found -> Assertions.fail("accepted: " + found))
                  .onFailure(cause -> assertThat(cause).isInstanceOf(Malformed.class))
                  .onFailure(cause -> assertThat(cause.message()).contains("script path '" + path + "'"));
    }

    @Test
    void theArguments_areAPathAndItsArgv() {
        assertThat(ScriptFile.arguments(List.of(PATH, "--verbose", "", "/abs", "-pl", "a;b", "$(x)")).isSuccess()).isTrue();
        assertThat(ScriptFile.arguments(List.of()).isFailure()).as("no file named").isTrue();
        assertThat(ScriptFile.arguments(List.of("--verbose", PATH)).isFailure()).as("an option before the file").isTrue();
        assertThat(ScriptFile.arguments(List.of(PATH, "a\u0000b")).isFailure()).as("a NUL in an argument").isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"100644", "100755", "100664"})
    void aRegularFile_isTheScript(String mode) {
        assertThat(ScriptFile.listing(PATH, entry(mode, "blob", PATH)).unwrap()).isEqualTo(PATH);
    }

    @ParameterizedTest
    @CsvSource({"120000,blob,script-symlink", "040000,tree,script-directory", "160000,commit,script-submodule"})
    void anEntryThatIsNoRegularFile_isRefusedByName(String mode, String type, String name) {
        var cause = failure(entry(mode, type, PATH));

        assertThat(cause).isInstanceOf(Unusable.class);
        assertThat(cause.message()).isEqualTo(name + ": " + PATH);
    }

    @Test
    void nothingListed_orAnotherPath_isAbsent() {
        assertThat(failure("").message()).isEqualTo("script-absent: " + PATH);
        assertThat(failure(entry("100644", "blob", "ops/check.sh.bak")).message()).isEqualTo("script-absent: " + PATH);
        assertThat(failure(entry("100644", "blob", PATH) + entry("100644", "blob", PATH)).message()).as("two entries").isEqualTo("script-absent: " + PATH);
        assertThat(failure("fatal: not a tree object").message()).isEqualTo("script-absent: " + PATH);
    }

    @Test
    void theListingCommand_readsThePathLiterallyFromTheRoot() {
        assertThat(ScriptFile.listingCommand(Raw.SHA, PATH)).containsExactly("--literal-pathspecs", "ls-tree", "-z", "--full-tree", Raw.SHA, "--", PATH);
    }
}
