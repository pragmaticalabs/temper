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

    /// #435 F2: spellings the first guard did not see.
    @Test
    void aPortZeroHeldInAVariable_isRed() {
        assertThat(redCount("int z = 0; var s = new ServerSocket(z);")).isEqualTo(1);
        assertThat(redCount("static final int ANY = 0; var a = new InetSocketAddress(host, ANY); s.bind(a);")).isEqualTo(1);
        assertThat(redCount("int port = 8080; var s = new ServerSocket(port, 5, host);")).isZero();
    }

    @Test
    void aZeroInParenthesesOrOtherRadix_isRed() {
        assertThat(redCount("var s = new ServerSocket((0));")).isEqualTo(1);
        assertThat(redCount("var s = new ServerSocket(0x0);")).isEqualTo(1);
    }

    @Test
    void aFactoryCreatedServerSocket_isRed() {
        assertThat(redCount("var s = ServerSocketFactory.getDefault().createServerSocket(0);")).isEqualTo(1);
        assertThat(redCount("var s = factory.createServerSocket();")).isEqualTo(1);
        assertThat(redCount("var s = factory.createServerSocket(port, 5);")).isZero();
    }

    @Test
    void aDatagramSocketOnAnyPort_isRed() {
        assertThat(redCount("try (var d = new DatagramSocket(0)) { return d.getLocalPort(); }")).isEqualTo(1);
        assertThat(redCount("var d = new DatagramSocket();")).isEqualTo(1);
        assertThat(redCount("var d = new DatagramSocket(port);")).isZero();
    }

    @Test
    void anAddressNestedDeeperThanOneParenthesis_isRed() {
        assertThat(redCount("s.bind(new InetSocketAddress(InetAddress.getByName(host(x)), 0));")).isEqualTo(1);
        assertThat(redCount("s.bind(new InetSocketAddress(InetAddress.getByName(h(f(x))), 0));")).isEqualTo(1);
        assertThat(redCount("s.bind(new InetSocketAddress(InetAddress.getByName(h(x)), 8080));")).isZero();
    }

    @Test
    void anUnresolvedAddressOnPortZero_isRed() {
        assertThat(redCount("s.bind(InetSocketAddress.createUnresolved(\"127.0.0.1\", 0));")).isEqualTo(1);
    }

    @Test
    void aServerStoppedInATestAfterItsPortWasRead_isRed() {
        assertThat(redCount("class T { @Test void t() { var port = server.getAddress().getPort(); server.stop(0); use(port); } }")).isEqualTo(1);
    }

    @Test
    void aServerStoppedInATestWhoseHelperReadsItsPort_isRed() {
        assertThat(redCount("class T { String url() { return \"h:\" + ci.getAddress().getPort(); } @Test void t() { ci.stop(0); call(url()); } }")).isEqualTo(1);
    }

    @Test
    void aFixtureClosedInATestAfterItsUrlWasRead_isRed() {
        assertThat(redCount("class T { @Test void t() { var url = controller.url(); controller.close(); call(url); } }")).isEqualTo(1);
        assertThat(redCount("class T { @Test void t() { var c = held.getLocalPort(); held.close(); call(c); } }")).isEqualTo(1);
    }

    @Test
    void aServerStoppedInATeardown_isNotRed() {
        assertThat(redCount("class T { String url() { return \"h:\" + server.getAddress().getPort(); } @AfterEach void down() { server.stop(0); } }")).isZero();
        assertThat(redCount("class F { String url() { return \"h:\" + server.getAddress().getPort(); } public void close() { server.stop(0); } }")).isZero();
    }

    @Test
    void aStopOfAServerWhosePortWasNeverRead_isNotRed() {
        assertThat(redCount("class T { @Test void t() { other.getAddress().getPort(); server.stop(0); } }")).isZero();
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
