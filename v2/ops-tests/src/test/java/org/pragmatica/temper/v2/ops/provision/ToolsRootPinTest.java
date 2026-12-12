package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// #330: the toolchain's root directory is named by the definition's `root` line and also by three literals that cannot read it (root-io's TOOLS_PARENT, which confines install-tarball;
/// the provisioner's TOOLS_ROOT; the install-writes row the S3 gate reads). A literal that drifts from the definition is a provisioned host the unit's PATH does not point at: red here.
class ToolsRootPinTest {
    private static final Path DEFINITION = ProvisionFixture.ROOT_IO.resolveSibling("../provision/toolchain").normalize();
    private static final Path PROVISION = ProvisionFixture.ROOT_IO.resolveSibling("../provision/temper-provision").normalize();

    private static String root() throws Exception {
        return Files.readAllLines(DEFINITION).stream().filter(l -> l.startsWith("root ")).map(l -> l.split("\\s+")[1]).findFirst().orElseThrow();
    }

    @Test
    void rootIosConfinementIsTheDefinitionsRoot() throws Exception {
        var m = Pattern.compile("TOOLS_PARENT = \\(([^)]*)\\)").matcher(Files.readString(ProvisionFixture.ROOT_IO));

        assertThat(m.find()).isTrue();
        assertThat("/" + Arrays.stream(m.group(1).split(",")).map(p -> p.strip().replace("\"", "")).collect(Collectors.joining("/"))).isEqualTo(root());
    }

    @Test
    void theProvisionersRootIsTheDefinitionsRoot() throws Exception {
        assertThat(Files.readString(PROVISION)).contains("TOOLS_ROOT = \"" + root() + "\"");
    }

    @Test
    void theInstallWritesTableNamesTheDefinitionsRootAsAProvisionTree() throws Exception {
        assertThat(Files.readAllLines(ProvisionFixture.INSTALL_WRITES)).contains(root() + " tree provision");
    }
}
