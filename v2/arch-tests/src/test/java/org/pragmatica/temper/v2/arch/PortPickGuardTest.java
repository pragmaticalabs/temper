package org.pragmatica.temper.v2.arch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// The failure inputs of `PortPickGuardArchTest`: each old release-then-use spelling, planted, must be red; the sound spellings and mentions in comments or literals must not. A guard that cannot
/// go red proves nothing about the real tree staying green.
class PortPickGuardTest {
    @TempDir
    Path repo;

    private static int redCount(String source) {
        return PortPickGuard.violations("Planted.java", source).size();
    }

    @Test
    void theOldPickWithTryWithResources_isRed() {
        assertThat(redCount("try (var s = new ServerSocket(0)) { port = s.getLocalPort(); }")).isEqualTo(1);
    }

    @Test
    void theOldPickWithBacklogAndLoopback_isRed() {
        assertThat(redCount("try (var s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { return s.getLocalPort(); }")).isEqualTo(1);
    }

    @Test
    void aQualifiedConstructor_isRed() {
        assertThat(redCount("return new java.net.ServerSocket(0);")).isEqualTo(1);
    }

    @Test
    void aChannelBoundToAddressPortZero_isRed() {
        assertThat(redCount("var c = ServerSocketChannel.open().bind(new InetSocketAddress(0)); return ((InetSocketAddress) c.getLocalAddress()).getPort();")).isEqualTo(1);
    }

    @Test
    void aChannelBoundToNull_isRed() {
        assertThat(redCount("var c = ServerSocketChannel.open(); c.bind(null);")).isEqualTo(1);
    }

    @Test
    void anAddressWithPortZeroForABind_isRed() {
        assertThat(redCount("s.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));")).isEqualTo(1);
        assertThat(redCount("var a = new InetSocketAddress(\"127.0.0.1\",\n 0); s.bind(a);")).isEqualTo(1);
    }

    @Test
    void aNoArgServerSocketThenBindZero_isRed() {
        assertThat(redCount("var s = new ServerSocket(); s.bind(new InetSocketAddress(0));")).isEqualTo(2);
    }

    @Test
    void aServerThatBindsPortZeroItselfAndANonZeroPort_areNotRed() {
        assertThat(redCount("HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);")).isZero();
        assertThat(redCount("HttpServer.create(\n new InetSocketAddress(\"127.0.0.1\", 0), 0); s.bind(new InetSocketAddress(host, 8080)); s.bind(UnixDomainSocketAddress.of(p));")).isZero();
    }

    @Test
    void theNoArgConstructor_isRed() {
        assertThat(redCount("var s = new ServerSocket(); s.bind(null);")).as("the constructor and the bind(null) are each a hit").isEqualTo(2);
    }

    @Test
    void whitespaceAndLineBreaksDoNotHideIt() {
        assertThat(redCount("var s = new   ServerSocket(\n   0 );")).isEqualTo(1);
    }

    @Test
    void aKnownPort_aHelperCall_aServerThatBindsItself_areNotRed() {
        assertThat(redCount("new ServerSocket(port, 5, InetAddress.getLoopbackAddress()); PortAcquisition.listener(); UnlistenedPort.hold();")).isZero();
        assertThat(redCount("HttpServer.create(new InetSocketAddress(\"127.0.0.1\", 0), 0);")).isZero();
    }

    @Test
    void aMentionInACommentOrLiteral_isNotRed() {
        assertThat(redCount("// new ServerSocket(0) was the old pick\n/// new ServerSocket(0)\n/* new ServerSocket(0) */ var s = \"new ServerSocket(0)\";")).isZero();
    }

    @Test
    void aPlantedFileUnderATestTree_isRedAndNamedByItsPath() throws IOException {
        plant("v2/some-module/src/test/java/p/Bad.java", "class Bad { int p() throws Exception { try (var s = new java.net.ServerSocket(0)) { return s.getLocalPort(); } } }");

        assertThat(PortPickGuard.violationsUnder(repo)).singleElement().asString().startsWith("v2/some-module/src/test/java/p/Bad.java:1: ");
    }

    @Test
    void aViolationNamesItsFileAndLine_andCommentsDoNotShiftTheLine() throws IOException {
        plant("v2/m/src/test/java/p/Late.java", "/* a\ncomment */\n// new ServerSocket(0)\nclass Late {\n  Object o() throws Exception {\n    return new java.net.ServerSocket(0);\n  }\n}");

        assertThat(PortPickGuard.violationsUnder(repo)).singleElement().asString().contains("Late.java").contains("Late.java:6: ");
    }

    @Test
    void aPlantedFileUnderOps_isRed() throws IOException {
        plant("ops/v2/x/src/test/java/p/Bad.java", "class Bad { Object o() throws Exception { return new java.net.ServerSocket(0); } }");

        assertThat(PortPickGuard.violationsUnder(repo)).hasSize(1);
    }

    @Test
    void theHelperAtItsOwnPath_isAllowed_aCopyAtAnotherPath_isNot() throws IOException {
        var spelling = "class PortAcquisition { Object o() throws Exception { return new java.net.ServerSocket(0); } }";

        plant("v2/ops-tests/src/test/java/org/pragmatica/temper/v2/ops/PortAcquisition.java", spelling);
        assertThat(PortPickGuard.violationsUnder(repo)).isEmpty();

        plant("v2/other/src/test/java/PortAcquisition.java", spelling);
        assertThat(PortPickGuard.violationsUnder(repo)).hasSize(1);
    }

    @Test
    void aMainSourceIsNotScanned() throws IOException {
        plant("v2/m/src/main/java/p/Main.java", "class Main { Object o() throws Exception { return new java.net.ServerSocket(0); } }");

        assertThat(PortPickGuard.violationsUnder(repo)).isEmpty();
    }

    @Test
    void theSoakFixtureIsHeldOnlyByAStaticField() {
        assertThat(PortPickGuard.holdsItStatically("private static ServerSocket held;")).isTrue();
        assertThat(PortPickGuard.holdsItStatically("var listener = new ServerSocket(0);")).isFalse();
    }

    private void plant(String relative, String source) throws IOException {
        var file = repo.resolve(relative);

        Files.createDirectories(file.getParent());
        Files.writeString(file, source);
    }
}
