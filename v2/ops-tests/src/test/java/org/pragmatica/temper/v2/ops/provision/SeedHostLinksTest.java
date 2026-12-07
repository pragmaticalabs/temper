package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;


/// W4 and W9 are links laid by root-io's `symlink` verb (target exactly `../temper-docker.service` and `m2-seed-empty`). The first test is red until the root-io branch that
/// adds the verb is merged: the fixture's shim stands in for the verb in every other class, never here.
class SeedHostLinksTest {
    @TempDir
    Path work;

    SeedHostFixture fx;

    @BeforeEach
    void setUp() throws Exception {
        fx = new SeedHostFixture(work);
    }

    @AfterEach
    void tearDown() throws Exception {
        fx.relax();
    }

    @Test
    void theRealRootIoHasTheSymlinkVerb() throws Exception {
        assertThat(Files.readString(SeedHostFixture.ROOT_IO)).contains("def cmd_symlink");
    }

    @Test
    void theLinksPointAtExactlyTheirTargets() throws Exception {
        assertThat(fx.apply("--through", "S2").rc()).isZero();

        var docker = fx.root.resolve("etc/systemd/user/default.target.wants/temper-docker.service");
        var seed = fx.root.resolve("srv/temper/m2-seed");

        assertThat(Files.readSymbolicLink(docker)).isEqualTo(Path.of("../temper-docker.service"));
        assertThat(Files.readSymbolicLink(seed)).isEqualTo(Path.of("m2-seed-empty"));
        assertThat(docker.toRealPath()).isEqualTo(fx.root.resolve("etc/systemd/user/temper-docker.service").toRealPath());
        assertThat(seed.toRealPath()).isEqualTo(fx.root.resolve("srv/temper/m2-seed-empty").toRealPath());
    }

    @Test
    void theLinksAreLaidByTheSymlinkVerbWithThoseTargets() throws Exception {
        assertThat(fx.apply("--through", "S2").rc()).isZero();
        assertThat(fx.writeCalls(0)).contains("symlink ../temper-docker.service /etc/systemd/user/default.target.wants/temper-docker.service",
                                              "symlink m2-seed-empty /srv/temper/m2-seed");
    }

    @Test
    void theSeedDirectoryIsRootsAndReadOnly() throws Exception {
        assertThat(fx.apply("--through", "S2").rc()).isZero();
        assertThat(java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.root.resolve("srv/temper/m2-seed-empty")))).isEqualTo("r-xr-xr-x");
        assertThat(java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(fx.root.resolve("srv/temper")))).isEqualTo("rwxr-xr-x");
    }

    @Test
    void aLinkWhereAFileIsExpectedIsRefused() throws Exception {
        Files.createDirectories(fx.root.resolve("etc/systemd/user"));
        fx.plant("elsewhere", "[Service]\n");
        Files.createSymbolicLink(fx.root.resolve("etc/systemd/user/temper-docker.service"), Path.of("../../../elsewhere"));
        fx.tighten();

        var before = fx.snapshot();

        fx.assertRefused(fx.apply(), before);
    }
}
