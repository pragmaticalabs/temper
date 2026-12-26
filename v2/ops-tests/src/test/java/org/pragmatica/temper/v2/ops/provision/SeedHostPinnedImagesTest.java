package org.pragmatica.temper.v2.ops.provision;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.assertj.core.api.Assertions.assertThat;


/// C-T513 condition 2: no host comes up without the pinned probe images. The apply inspects each image by digest on temper's own docker, pulls the absent ones by digest, tags them with the name the
/// ITs use and inspects again; a host that cannot hold them FAILS the apply. The digests are a copy of `PinnedImage.REQUIRED`, and this test fails when the copy and the Java differ.
/// Tests run side by side: each owns its @TempDir fixture, and the class shares only read-only inputs.
@Execution(ExecutionMode.CONCURRENT)
class SeedHostPinnedImagesTest {
    private static final String POSTGRES = "postgres@sha256:32d89e53fae4fdd5b1dfc4d5b3bab30ddc63bc11828467ac89f80e4fcb9ae585";
    private static final String RYUK = "testcontainers/ryuk@sha256:dd3f023a6ed7015b3f95a49ccd65a2daf0c56e681422c12952b19a810dfa6298";
    private static final Path PINNED_IMAGE = Path.of("..", "temper-agent", "src", "main", "java", "org", "pragmatica", "temper", "v2", "agent", "unit", "PinnedImage.java")
                                                 .toAbsolutePath()
                                                 .normalize();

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
    void absentImages_arePulledByDigest_tagged_andVerified() throws Exception {
        var run = fx.apply();

        assertThat(run.rc()).isZero();
        assertThat(Files.readAllLines(work.resolve("images.present"))).contains(POSTGRES, RYUK, "postgres:16-alpine", "testcontainers/ryuk:0.12.0");
        assertThat(fx.trace()).contains("pull " + POSTGRES, "pull " + RYUK, "tag " + POSTGRES + " postgres:16-alpine", "tag " + RYUK + " testcontainers/ryuk:0.12.0");
        assertThat(run.out()).contains("2 pinned images present by digest");
    }

    @Test
    void imagesAlreadyHeld_areNotPulledAgain() throws Exception {
        Files.writeString(work.resolve("images.present"), POSTGRES + "\n" + RYUK + "\npostgres:16-alpine\ntestcontainers/ryuk:0.12.0\n");

        assertThat(fx.apply().rc()).isZero();
        assertThat(fx.trace()).doesNotContain(" pull ");
    }

    @Test
    void aRerunWithTheImagesHeld_makesNoPullAndNoTag() throws Exception {
        assertThat(fx.apply().rc()).isZero();

        var drops = fx.dropLines().size();

        assertThat(fx.apply().rc()).isZero();
        assertThat(fx.dockerWrites(drops)).isEmpty();
    }

    @Test
    void aPullThatFails_failsTheApply_noHostComesUpWithoutTheImages() throws Exception {
        Files.writeString(work.resolve("pull.fail"), "");

        var run = fx.apply();

        assertThat(run.rc()).isNotZero();
        assertThat(run.out()).contains("pull");
    }

    @Test
    void aDockerThatNeverAnswers_failsTheApply() throws Exception {
        Files.writeString(work.resolve("docker.down"), "");

        assertThat(fx.apply().rc()).isNotZero();
    }

    @Test
    void theDigestsAreTheJavaPins() throws Exception {
        var java = Files.readString(PINNED_IMAGE);

        assertThat(java).contains(POSTGRES.substring(POSTGRES.indexOf('@') + 1)).contains(RYUK.substring(RYUK.indexOf('@') + 1));
    }
}
