package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.pragmatica.temper.v2.ops.HermeticProcess;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.ops.install.AgentInstallFixture.*;

/// INSTALL A2 (C-INSTALL-PLAN GAP-4; invariants I2, I3, I5, I6 of the plan's section 3 for the agent installer): `ops/v2/install/agent-install` runs as uid
/// temper, never root, and turns a verified `agent-<TIP>.tar` into a running user unit. Every failing input below must REFUSE (exit 3, `REFUSE:` on stderr)
/// before the first write under the home, which the snapshot comparison pins.
class AgentInstallTest {
    private static final String UNIT_DIR = ".config/systemd/user";
    private static final String GIT_SLICE = "[Unit]\nDescription=git of the temper agent (temper#567)\n\n[Slice]\nMemoryMax=infinity\nMemorySwapMax=0\n";

    private static void refused(AgentInstallFixture.Outcome o, String why) {
        assertThat(o.rc()).as("out=%s err=%s", o.out(), o.err()).isEqualTo(3);
        assertThat(o.err()).contains("REFUSE:").containsIgnoringCase(why);
    }

    @Test
    void live_unpacksLinksAndStartsTheUnit(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var tar = host.bundle(TIP, "jar-one");
        var out = host.live(tar, TIP);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();

        var home = host.home();

        assertThat(home.resolve(".temper/agent-" + TIP)).isDirectory();
        assertThat(Files.readString(home.resolve(".temper/agent-" + TIP + "/agent.jar"))).isEqualTo("jar-one");
        assertThat(home.resolve(".temper/agent-" + TIP + "/job.sh")).isExecutable();
        assertThat(home.resolve(".temper/agent-" + TIP + "/temper-terms")).isExecutable();
        assertThat(Files.isSymbolicLink(home.resolve(".temper/agent"))).isTrue();
        assertThat(Files.readSymbolicLink(home.resolve(".temper/agent")).toString()).isEqualTo("agent-" + TIP);
        assertThat(Files.readString(home.resolve(UNIT_DIR + "/temper-agent.service"))).isEqualTo(Files.readString(UNIT));
        assertThat(host.systemctlCalls()).contains("--user daemon-reload", "--user enable --now temper-agent.service");
    }

    @Test
    void live_limitsComeOnlyFromTemperTermsDerive_writtenAsBytes(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var out = host.live(host.bundle(TIP, "jar"), TIP);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        assertThat(host.home().resolve(UNIT_DIR + "/temper-agent.service.d/10-limits.conf")).as("agent-install writes 10-limits.conf").exists();
        assertThat(host.home().resolve(".temper/agent-limits.env")).as("agent-install writes agent-limits.env").exists();
        assertThat(Files.readString(host.home().resolve(UNIT_DIR + "/temper-agent.service.d/10-limits.conf"))).isEqualTo("[Service]\nMemoryMax=" + STUB_MAX + "\n");
        assertThat(Files.readString(host.home().resolve(".temper/agent-limits.env"))).isEqualTo(limits(STUB_XMX));
    }

    @Test
    void live_withTheRealTermsProgram_writesExactlyWhatItAnswers(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var tar = host.bundle(TIP, "jar", host.realTerms(), List.of());
        var out = host.live(tar, TIP);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        assertThat(host.home().resolve(UNIT_DIR + "/temper-agent.service.d/10-limits.conf")).as("agent-install writes 10-limits.conf").exists();
        assertThat(host.home().resolve(".temper/agent-limits.env")).as("agent-install writes agent-limits.env").exists();

        var max = Files.readString(host.home().resolve(UNIT_DIR + "/temper-agent.service.d/10-limits.conf"));
        var xmx = Files.readString(host.home().resolve(".temper/agent-limits.env"));

        assertThat(max).matches("\\[Service\\]\nMemoryMax=[1-9][0-9]{6,}\n");
        assertThat(xmx).matches("TEMPER_AGENT_XMX=[1-9][0-9]{6,}\nTEMPER_AGENT_GIT_MAX=536870912\n");
        // The program's own answers, asked the same way: the installer neither rounds nor defaults.
        var ask = HermeticProcess.start(new ProcessBuilder("python3", "-I", host.home().resolve(".temper/agent-" + TIP + "/temper-terms").toString(), "derive", "agent", "memory_max"));

        assertThat(new String(ask.getInputStream().readAllBytes()).trim()).isEqualTo(max.substring(max.indexOf('=') + 1).trim());
    }

    @Test
    void live_aRefusingTermsProgram_refusesBeforeAnyWrite(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var before = host.snapshot();
        var out = host.live(host.bundle(TIP, "jar", stubTerms(true), List.of()), TIP);

        refused(out, "derive");
        assertThat(host.snapshot()).isEqualTo(before);
        assertThat(host.systemctlCalls()).isEmpty();
    }

    /// C-439 (#439): a heap that, with the non-heap budget, does not fit MemoryMax is not rendered; at the 75 % pair the unit had on c14 and c15 (1207959552 of 1610625081) it was.
    @Test
    void live_aHeapThatDoesNotFitMemoryMaxBesideTheNonHeapBudget_isRefusedBeforeAnyWrite(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var before = host.snapshot();
        var out = host.live(host.bundle(TIP, "jar", stubTerms("1610625081", "1207959552", "603979776"), List.of()), TIP);

        refused(out, "exceeds MemoryMax");
        assertThat(host.snapshot()).isEqualTo(before);
        assertThat(host.systemctlCalls()).isEmpty();
    }

    @Test
    void live_aHeapThatJustFitsMemoryMaxBesideTheNonHeapBudget_isWritten(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var out = host.live(host.bundle(TIP, "jar", stubTerms("1610625081", "1006632960", "603979776"), List.of()), TIP);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        assertThat(Files.readString(host.home().resolve(".temper/agent-limits.env"))).isEqualTo(limits("1006632960"));
    }

    /// C-439 (#439), the boundary: xmx + non-heap == MemoryMax (MiB-aligned 1536 MiB = 960 + 576) is written; one MiB over is refused before any write. Pins `-le` on both sides of equality.
    @Test
    void live_aHeapThatFitsMemoryMaxExactly_isWritten(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var out = host.live(host.bundle(TIP, "jar", stubTerms("1610612736", "1006632960", "603979776"), List.of()), TIP);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        assertThat(Files.readString(host.home().resolve(".temper/agent-limits.env"))).isEqualTo(limits("1006632960"));
    }

    /// temper#582: the figure is the limit of each git run, and the slice of the scopes has none: the inodes of checked-out files stay charged to the slice after git has ended,
    /// and under a shared limit they killed a later git that was itself small.
    @Test
    void live_theGitFigureIsWrittenToTheAgentsLimits_andTheSliceOfItsScopesHasNoLimit(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var out = host.live(host.bundle(TIP, "jar"), TIP);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        assertThat(host.home().resolve(UNIT_DIR + "/temper-git.slice")).content().isEqualTo(GIT_SLICE);
    }

    @Test
    void live_termsWithoutAGitFigure_areRefusedBeforeAnyWrite(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var before = host.snapshot();
        var stub = stubTerms(STUB_MAX, STUB_XMX, STUB_NON_HEAP).replace("'derive agent git_max'", "'derive agent nothing'");
        var out = host.live(host.bundle(TIP, "jar", stub, List.of()), TIP);

        refused(out, "derive agent git_max failed");
        assertThat(out.err()).as("the way back to an older release is that release's own installer").contains(".prev/install/agent-install");
        assertThat(host.snapshot()).isEqualTo(before);
    }

    @Test
    void live_aHeapOneMiBOverMemoryMax_isRefusedBeforeAnyWrite(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var before = host.snapshot();
        var out = host.live(host.bundle(TIP, "jar", stubTerms("1610612736", "1007681536", "603979776"), List.of()), TIP);

        refused(out, "exceeds MemoryMax");
        assertThat(host.snapshot()).isEqualTo(before);
        assertThat(host.systemctlCalls()).isEmpty();
    }

    @Test
    void live_aFigureThatIsNotADecimalCount_isRefused(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var odd = "print('8G')\n";
        var out = host.live(host.bundle(TIP, "jar", odd, List.of()), TIP);

        refused(out, "derive");
        assertThat(host.snapshot()).isEmpty();
    }

    @Test
    void rerun_changesNothing_noReloadNoRestart(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var tar = host.bundle(TIP, "jar");

        assertThat(host.live(tar, TIP).rc()).isZero();
        assertThat(host.home().resolve(".temper/agent-" + TIP + "/agent.jar")).as("the rerun compares against a real install").exists();
        assertThat(host.systemctlCalls()).as("the first run enabled the unit").anyMatch(c -> c.contains("enable"));

        var before = host.snapshot();
        var calls = host.systemctlCalls().size();
        var again = host.live(tar, TIP);

        assertThat(again.rc()).as("out=%s err=%s", again.out(), again.err()).isZero();
        assertThat(host.snapshot()).isEqualTo(before);
        assertThat(host.systemctlCalls().subList(calls, host.systemctlCalls().size())).doesNotContain("--user daemon-reload").noneMatch(c -> c.contains("restart"));
    }

    @Test
    void upgrade_isANewDirAndARelink_theOldDirStays(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);

        assertThat(host.live(host.bundle(TIP, "jar-one"), TIP).rc()).isZero();
        assertThat(host.home().resolve(".temper/agent-" + TIP + "/agent.jar")).as("the first install unpacks agent.jar").exists();

        var old = Files.readString(host.home().resolve(".temper/agent-" + TIP + "/agent.jar"));
        var out = host.live(host.bundle(TIP2, "jar-two"), TIP2);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        assertThat(Files.readSymbolicLink(host.home().resolve(".temper/agent")).toString()).isEqualTo("agent-" + TIP2);
        assertThat(Files.readString(host.home().resolve(".temper/agent-" + TIP2 + "/agent.jar"))).isEqualTo("jar-two");
        assertThat(Files.readString(host.home().resolve(".temper/agent-" + TIP + "/agent.jar"))).isEqualTo(old);
        assertThat(host.systemctlCalls()).anyMatch(c -> c.contains("restart") && c.contains("temper-agent.service"));
        try (Stream<Path> names = Files.list(host.home().resolve(".temper"))) {
            assertThat(names.map(p -> p.getFileName().toString()).toList()).as("no staging or temporary link left behind")
                                                                         .containsExactlyInAnyOrder("agent", "agent-" + TIP, "agent-" + TIP2, "agent-limits.env");
        }
    }

    /// #441: `temper-update` verify allows exactly ONE agent start per install after the journal cursor. The fake unit counts every start (enable --now of
    /// an inactive unit, every restart), so the count is the verify's own measure. The drain gate leaves the agent stopped; a start of it already loads the new jar.
    @Test
    void install_startsTheAgentExactlyOnce_whetherItWasGateStoppedOrRunning(@TempDir Path dir) throws Exception {
        var table = new LinkedHashMap<String, int[]>();

        table.put("gate-stopped, jar changed", new int[]{0, 1, 1});
        table.put("failed, jar changed", new int[]{2, 1, 1});
        table.put("running, jar changed", new int[]{1, 1, 1});
        table.put("running, nothing changed", new int[]{1, 0, 0});
        for (var row : table.entrySet()) {
            var host = new AgentInstallFixture(dir.resolve(row.getKey().replace(", ", "-").replace(' ', '_')));
            var first = host.live(host.bundle(TIP, "jar-one"), TIP);

            assertThat(first.rc()).as("%s: out=%s err=%s", row.getKey(), first.out(), first.err()).isZero();
            host.agentState(switch (row.getValue()[0]) {case 1 -> "active"; case 2 -> "failed"; default -> null;});

            var before = host.starts();
            var again = row.getValue()[1] == 1 ? host.live(host.bundle(TIP2, "jar-two"), TIP2) : host.live(host.bundle(TIP, "jar-one"), TIP);

            assertThat(again.rc()).as("%s: out=%s err=%s", row.getKey(), again.out(), again.err()).isZero();
            assertThat(host.starts() - before).as("%s: starts caused by the install", row.getKey()).isEqualTo(row.getValue()[2]);
            if (row.getKey().startsWith("failed")) {
                assertThat(host.systemctlCalls()).as("%s: a failed unit is started by enable --now, not restarted", row.getKey()).noneMatch(c -> c.contains("restart"));
            }
        }
    }

    /// #441: only inactive and failed count as "not running" (enable --now is then a real start of the unit). Every other answer (activating, deactivating,
    /// reloading, anything unreadable) may be an old jar in memory or in flight, so the restart stays: a stale jar is never left silently, an extra start is
    /// caught loudly by verify.
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"activating", "deactivating", "reloading", "maintenance", "", "nonsense-word"})
    void install_restartsAnAgentInAnyStateButInactiveOrFailed(String state, @TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);

        assertThat(host.live(host.bundle(TIP, "jar-one"), TIP).rc()).isZero();
        host.agentState(state);

        var before = host.starts();
        var out = host.live(host.bundle(TIP2, "jar-two"), TIP2);

        assertThat(out.rc()).as("%s: out=%s err=%s", state, out.out(), out.err()).isZero();
        assertThat(host.starts() - before).as("%s: the restart is the one start", state).isEqualTo(1);
        assertThat(host.systemctlCalls()).as("%s", state).anyMatch(c -> c.contains("restart"));
    }

    /// #441: an is-active that fails to answer (empty output, non-zero exit that is not the inactive/failed answer) is unreadable, so the restart stays.
    @Test
    void install_restartsTheAgent_whenIsActiveCannotBeRead(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);

        assertThat(host.live(host.bundle(TIP, "jar-one"), TIP).rc()).isZero();
        host.agentState("");
        host.isActiveExits(1);

        var before = host.starts();
        var out = host.live(host.bundle(TIP2, "jar-two"), TIP2);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        assertThat(host.starts() - before).as("the restart is the one start").isEqualTo(1);
        assertThat(host.systemctlCalls()).anyMatch(c -> c.contains("restart"));
    }

    @Test
    void sameTipDifferentBytes_isRefused_noUpgradeInPlace(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);

        assertThat(host.live(host.bundle(TIP, "jar-one"), TIP).rc()).isZero();

        var before = host.snapshot();
        var out = host.live(host.bundle(TIP, "jar-DIFFERENT"), TIP);

        refused(out, "differ");
        assertThat(host.snapshot()).isEqualTo(before);
    }

    @Test
    void agentThatIsARealDirectory_isRefused_neverReplaced(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);

        Files.createDirectories(host.home().resolve(".temper/agent"));

        var before = host.snapshot();
        var out = host.live(host.bundle(TIP, "jar"), TIP);

        refused(out, "agent");
        assertThat(host.snapshot()).isEqualTo(before);
    }

    @Test
    void dry_isTheDefault_writesNothing_callsNoSystemctl(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var tar = host.bundle(TIP, "jar");
        var out = host.run("--bundle", tar.toString(), "--sha256", sha256(tar));

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        assertThat(out.out()).contains("would").doesNotContain("did:");
        assertThat(host.snapshot()).isEmpty();
        assertThat(host.systemctlCalls()).isEmpty();
    }

    @Test
    void live_withATipThatIsNotTheBundles_isRefused(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var tar = host.bundle(TIP, "jar");

        refused(host.run("--bundle", tar.toString(), "--sha256", sha256(tar), "--live", TIP2), "tip");
        assertThat(host.snapshot()).isEmpty();
    }

    @Test
    void aBundleNotNamedAfterA40HexTip_isRefused(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var dev = host.bundle("dev", "jar");

        refused(host.run("--bundle", dev.toString(), "--sha256", sha256(dev), "--live", "dev"), "name");
        assertThat(host.snapshot()).isEmpty();
    }

    @Test
    void aFlippedByte_failsTheSha256_beforeAnythingIsUnpacked(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var tar = host.bundle(TIP, "jar");
        var good = sha256(tar);
        var bytes = Files.readAllBytes(tar);

        bytes[600] ^= 1;
        Files.write(tar, bytes);

        var out = host.run("--bundle", tar.toString(), "--sha256", good, "--live", TIP);

        refused(out, "sha256");
        assertThat(host.snapshot()).isEmpty();
        assertThat(host.systemctlCalls()).isEmpty();
    }

    @Test
    void aBundleWithAnExtraSymlinkDirOrFile_isRefused(@TempDir Path dir) throws Exception {
        for (var extra : List.of("link", "sub/x", "extra.txt")) {
            var host = new AgentInstallFixture(Files.createDirectory(dir.resolve("h-" + extra.replace('/', '_'))));
            var out = host.live(host.bundle(TIP, "jar", stubTerms(false), List.of(extra)), TIP);

            refused(out, "member");
            assertThat(host.snapshot()).as(extra).isEmpty();
        }
    }

    @Test
    void agentEnvAbsent_orWithTheWrongOwnerOrMode_isRefused_hostUntouched(@TempDir Path dir) throws Exception {
        for (var answer : List.of("root:temper 644", "root:root 640", "temper:temper 640", "root:temper 660", "root:temper 600")) {
            var host = new AgentInstallFixture(Files.createDirectory(dir.resolve("h" + answer.replaceAll("\\W", "_"))));

            host.statAnswer(answer);

            var out = host.live(host.bundle(TIP, "jar"), TIP);

            refused(out, "agent.env");
            assertThat(host.snapshot()).as(answer).isEmpty();
            assertThat(host.systemctlCalls()).isEmpty();
        }

        var absent = new AgentInstallFixture(Files.createDirectory(dir.resolve("absent")));

        Files.delete(absent.etc().resolve("agent.env"));
        refused(absent.live(absent.bundle(TIP, "jar"), TIP), "agent.env");
        assertThat(absent.snapshot()).isEmpty();
    }

    @Test
    void theKeyFile_isNeverReadOrPrinted_onAnyPath(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var tar = host.bundle(TIP, "jar");
        var dry = host.run("--bundle", tar.toString(), "--sha256", sha256(tar));
        var live = host.live(tar, TIP);
        var bad = new AgentInstallFixture(Files.createDirectory(dir.resolve("bad")));

        bad.statAnswer("root:root 644");

        var refusal = bad.live(bad.bundle(TIP, "jar"), TIP);
        var seen = new StringBuilder(dry.out() + dry.err() + live.out() + live.err() + refusal.out() + refusal.err());

        host.systemctlCalls().forEach(seen::append);
        try (Stream<Path> walk = Files.walk(host.home())) {
            for (var p : (Iterable<Path>) walk.filter(Files::isRegularFile)::iterator) { seen.append(Files.readString(p)); }
        }
        assertThat(live.rc()).isZero();
        assertThat(host.home().resolve(".temper/agent")).as("the scan covers a finished install, not an empty host").exists();
        assertThat(host.systemctlCalls()).as("the scan covers the systemctl calls of a real install").isNotEmpty();
        assertThat(seen.toString()).doesNotContain("CANARY");
    }

    @Test
    void asRoot_isRefused_beforeAnyWrite(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var tar = host.bundle(TIP, "jar");
        var out = host.runWith(Map.of("FAKE_UID", "0"), "--bundle", tar.toString(), "--sha256", sha256(tar), "--live", TIP);

        refused(out, "root");
        assertThat(host.snapshot()).isEmpty();
    }

    @Test
    void withoutAUserManager_isRefused_inLiveMode(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var tar = host.bundle(TIP, "jar");
        var out = host.runWith(Map.of("XDG_RUNTIME_DIR", dir.resolve("absent-xdg").toString()), "--bundle", tar.toString(), "--sha256", sha256(tar), "--live", TIP);

        refused(out, "xdg_runtime_dir");
        assertThat(host.snapshot()).isEmpty();
    }

    @Test
    void keySetNotOneGeneration_isRefused_hostUntouched(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);

        host.keysRefuse(1);

        var out = host.live(host.bundle(TIP, "jar"), TIP);

        refused(out, "temper-keys check agent");
        assertThat(out.err()).contains("switching");
        assertThat(host.snapshot()).isEmpty();
        assertThat(host.systemctlCalls()).isEmpty();
    }

    @Test
    void keySetCheck_isAskedForTheAgentSet_inDryAndLive(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var tar = host.bundle(TIP, "jar");

        assertThat(host.run("--bundle", tar.toString(), "--sha256", sha256(tar)).rc()).isZero();
        assertThat(host.keysCalls()).containsExactly("check agent");
        assertThat(host.live(tar, TIP).rc()).isZero();
        assertThat(host.keysCalls()).containsExactly("check agent", "check agent");
    }

    @Test
    void temperKeysAbsent_isRefused(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);

        Files.delete(dir.resolve("lib/install/temper-keys"));

        var out = host.live(host.bundle(TIP, "jar"), TIP);

        refused(out, "temper-keys missing");
        assertThat(host.snapshot()).isEmpty();
    }

    @Test
    void unit_checksTheKeySetBeforeStart_asUidTemper_notWithPlus() throws Exception {
        var pre = Files.readAllLines(UNIT).stream().filter(l -> l.startsWith("ExecStartPre=")).toList();

        assertThat(pre).as("the unit refuses to start on a mixed key set (C-V268-R1 (b))").contains("ExecStartPre=/usr/local/lib/temper-v2/install/temper-keys check agent");
        assertThat(pre).as("on a user unit + grants nothing: no prefix on the keys check").noneMatch(l -> l.matches("ExecStartPre=[+!@:-]+.*temper-keys.*"));
        assertThat(pre.indexOf("ExecStartPre=/usr/local/lib/temper-v2/install/temper-keys check agent")).as("before the JVM-facing MemoryMax check").isZero();
    }

    @Test
    void usage_missingBundleOrSha_exits2(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);

        assertThat(host.run().rc()).isEqualTo(2);
        assertThat(host.run("--bundle", "x").rc()).isEqualTo(2);
        assertThat(host.run("--bogus").rc()).isEqualTo(2);
    }

    @Test
    void source_namesNoFigure_andOpensNoKeyFile() throws Exception {
        var code = Files.readAllLines(SCRIPT).stream().filter(l -> !l.stripLeading().startsWith("#")).toList();
        var unit = Files.readAllLines(UNIT).stream().filter(l -> !l.stripLeading().startsWith("#")).toList();

        assertThat(code).as("I5: no literal MemoryMax/Xmx figure, no long digit run").noneMatch(l -> l.matches(".*(MemoryMax=[0-9]|Xmx[0-9]|[0-9]{5,}).*"));
        assertThat(unit).noneMatch(l -> l.matches(".*(MemoryMax=[0-9]|Xmx[0-9]).*"));
        assertThat(code).as("I2: agent.env is only ever tested or statted").filteredOn(l -> l.contains("agent.env") || l.contains("AGENT_ENV"))
                        .allMatch(l -> l.contains("stat ") || l.contains("[ -e") || l.contains("AGENT_ENV=") || l.contains("refuse "));
        assertThat(Files.readAllLines(UNIT)).as("the unit reads the owner's file (root:temper 0640), not a temper-owned one").contains("EnvironmentFile=/etc/temper/agent.env");
    }

    /// The four files agent-install writes under the home, each with the bytes it must hold after a live run of a `TIP` bundle with the stub figures.
    private static Map<Path, String> written(AgentInstallFixture host) throws Exception {
        var map = new LinkedHashMap<Path, String>();

        map.put(host.home().resolve(UNIT_DIR + "/temper-agent.service"), Files.readString(UNIT));
        map.put(host.home().resolve(UNIT_DIR + "/temper-agent.service.d/10-limits.conf"), "[Service]\nMemoryMax=" + STUB_MAX + "\n");
        map.put(host.home().resolve(".temper/agent-limits.env"), limits(STUB_XMX));
        map.put(host.home().resolve(UNIT_DIR + "/temper-git.slice"), GIT_SLICE);
        return map;
    }

    private static String limits(String xmx) {
        return "TEMPER_AGENT_XMX=" + xmx + "\nTEMPER_AGENT_GIT_MAX=" + STUB_GIT_MAX + "\n";
    }

    private static String mode(Path p) throws Exception {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(p, LinkOption.NOFOLLOW_LINKS));
    }

    /// C-STK-R1 (4): the unit and both limits files are written by renaming a fresh temp file over the old one (mv -T, one rename(2)), never by a write
    /// into the old file: a hard link to the old file keeps the old bytes and the path names a new inode. A reader never sees a half-written file.
    @Test
    void live_writesTheUnitAndBothLimitsFilesByRename_neverInPlace(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var outside = Files.createDirectories(dir.resolve("outside"));
        var inodes = new LinkedHashMap<Path, Object>();

        for (var dest : written(host).keySet()) {
            Files.createDirectories(dest.getParent());
            Files.writeString(dest, "stale\n");
            Files.createLink(outside.resolve(dest.getFileName() + ".twin"), dest);
            inodes.put(dest, Files.getAttribute(dest, "unix:ino"));
        }

        var out = host.live(host.bundle(TIP, "jar"), TIP);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        for (var e : written(host).entrySet()) {
            var dest = e.getKey();

            assertThat(Files.readString(dest)).as("%s holds the new bytes", dest).isEqualTo(e.getValue());
            assertThat(Files.readString(outside.resolve(dest.getFileName() + ".twin"))).as("%s is replaced by rename (tmp + mv -T): a hard link to the old file keeps the old bytes", dest).isEqualTo("stale\n");
            assertThat(Files.getAttribute(dest, "unix:ino")).as("%s names a new inode after the write (rename, not an in-place write)", dest).isNotEqualTo(inodes.get(dest));
        }
    }

    /// C-STK-R1 (4), wrong-mode arm, on the REAL file mode (no fake stat answers for these paths): an existing unit or limits file that already holds the
    /// right bytes but has another mode is replaced by a 0644 file, never left as is.
    @Test
    void anExistingUnitOrLimitsFileWithTheWrongMode_isReplacedByA0644File(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var modes = List.of("rwxr-xr-x", "rw-rw-rw-", "rw-------", "rwxrwxr-x");
        var i = 0;

        for (var e : written(host).entrySet()) {
            Files.createDirectories(e.getKey().getParent());
            Files.writeString(e.getKey(), e.getValue());
            Files.setPosixFilePermissions(e.getKey(), PosixFilePermissions.fromString(modes.get(i++)));
        }

        var out = host.live(host.bundle(TIP, "jar"), TIP);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        for (var e : written(host).entrySet()) {
            assertThat(mode(e.getKey())).as("%s with the wrong mode is replaced, not left as is", e.getKey()).isEqualTo("rw-r--r--");
            assertThat(Files.readString(e.getKey())).isEqualTo(e.getValue());
        }
        assertThat(host.systemctlCalls()).as("a replaced unit or drop-in is reloaded").contains("--user daemon-reload");
    }

    /// C-STK-R1 (4), symlink arm, on REAL symlinks on disk: an existing unit or limits path that is a symlink is replaced by a regular 0644 file and is
    /// never followed: the link target keeps its bytes, whether it held the right bytes already (not taken as installed) or other bytes (not written through).
    @Test
    void anExistingUnitOrLimitsFileThatIsASymlink_isReplaced_neverFollowed(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var outside = Files.createDirectories(dir.resolve("outside"));
        var victims = new LinkedHashMap<Path, String>();
        var i = 0;

        for (var e : written(host).entrySet()) {
            var victim = outside.resolve("victim" + i);
            var bytes = i++ == 2 ? "victim\n" : e.getValue();

            Files.writeString(victim, bytes);
            Files.createDirectories(e.getKey().getParent());
            Files.createSymbolicLink(e.getKey(), victim);
            victims.put(victim, bytes);
        }

        var out = host.live(host.bundle(TIP, "jar"), TIP);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        for (var e : written(host).entrySet()) {
            assertThat(Files.isSymbolicLink(e.getKey())).as("%s: the symlink is replaced by a regular file", e.getKey()).isFalse();
            assertThat(mode(e.getKey())).isEqualTo("rw-r--r--");
            assertThat(Files.readString(e.getKey())).isEqualTo(e.getValue());
        }
        for (var v : victims.entrySet()) {
            assertThat(Files.readString(v.getKey())).as("%s: the link target is never written through", v.getKey()).isEqualTo(v.getValue());
        }
    }

    /// C-STK-R4: put()'s `[ ! -L "$dest" ]` guard. Each unit or limits path is a symlink to a victim that every OTHER no-op check accepts: a regular file,
    /// the right bytes, mode 0644 set with chmod (never left to the umask). The link is never taken as the installed file: it is replaced by a regular
    /// 0644 file, and the victim keeps its bytes and its mode.
    @Test
    void aSymlinkToAVictimThatPassesEveryOtherCheck_isNotTakenAsInstalled_andTheVictimIsUntouched(@TempDir Path dir) throws Exception {
        var host = new AgentInstallFixture(dir);
        var outside = Files.createDirectories(dir.resolve("outside"));
        var victims = new LinkedHashMap<Path, String>();
        var i = 0;

        for (var e : written(host).entrySet()) {
            var victim = outside.resolve("victim" + i++);

            Files.writeString(victim, e.getValue());
            Files.setPosixFilePermissions(victim, PosixFilePermissions.fromString("rw-r--r--"));
            Files.createDirectories(e.getKey().getParent());
            Files.createSymbolicLink(e.getKey(), victim);
            victims.put(victim, e.getValue());
        }

        var out = host.live(host.bundle(TIP, "jar"), TIP);

        assertThat(out.rc()).as("out=%s err=%s", out.out(), out.err()).isZero();
        for (var e : written(host).entrySet()) {
            assertThat(Files.isSymbolicLink(e.getKey())).as("%s: a symlink is never the installed file, however its target looks", e.getKey()).isFalse();
            assertThat(mode(e.getKey())).isEqualTo("rw-r--r--");
        }
        for (var v : victims.entrySet()) {
            assertThat(Files.readString(v.getKey())).as("%s: the victim's bytes", v.getKey()).isEqualTo(v.getValue());
            assertThat(mode(v.getKey())).as("%s: the victim's mode", v.getKey()).isEqualTo("rw-r--r--");
        }
    }

    @Test
    void source_relinksByRename_neverByUnlinkThenLink() throws Exception {
        var code = String.join("\n", Files.readAllLines(SCRIPT));

        assertThat(code).as("the relink is rename(2) over the old link: mv -T").contains("mv -T");
        assertThat(code).doesNotContain("ln -sfn").doesNotContain("ln -sf ");
    }
}
