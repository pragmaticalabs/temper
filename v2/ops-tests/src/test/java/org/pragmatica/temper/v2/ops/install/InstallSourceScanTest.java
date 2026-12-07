package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Every root write of `temper-install controller|terms` goes through root-io (plan section 3, brief: never a second writer). A source scan, because a second writer
/// is a way the behaviour tests cannot see until it is used. The scan strips comments and string literals' leading text only crudely, so a forbidden token must
/// not appear at all in the code.
class InstallSourceScanTest {
    static final List<String> FORBIDDEN = List.of("open(", "os.remove", "os.unlink", "os.rename", "os.replace", "os.symlink", "os.link", "os.chmod", "os.chown", "os.makedirs", "os.mkdir",
                                                  "os.rmdir", "shutil", "write_text", "write_bytes", "tempfile", "os.system", "import ctypes");

    @Test
    void theControllerAndTermsSectionNamesNoWriterOtherThanRootIo() throws Exception {
        var whole = Files.readString(InstallFixture.SCRIPT);
        var begin = whole.indexOf("==== BEGIN subcommand: controller, terms");
        var end = whole.indexOf("==== END subcommand: controller, terms");

        assertThat(begin).as("<<the marker lines of this lane are in the file>>").isNotNegative();
        assertThat(end).isGreaterThan(begin);

        var code = String.join("\n", whole.substring(begin, end).lines().map(l -> l.replaceFirst("#.*$", "")).toList());

        assertThat(FORBIDDEN.stream().filter(code::contains).toList()).as("<<a root write outside root-io>>").isEmpty();
        assertThat(code).as("<<the section really goes through root-io: this scan is not reading an empty file>>").contains("install-archive", "symlink", "install-from-commit");
    }
}
