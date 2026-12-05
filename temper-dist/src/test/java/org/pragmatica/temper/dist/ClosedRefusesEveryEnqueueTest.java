package org.pragmatica.temper.dist;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// temper v2 stage S0A, acceptance proof 1 (frozen/design-v2-r13j/stages/S0A.md "Acceptance proof", fence table sites (a), (b), (c)): on a closed fixture home every
/// enqueue site exits 77 with the exact refusal line and leaves `waiting/` and `running/` empty; a pre-S0A copy's `bb-build` fails its
/// ticket write and `waiting/` stays empty; on an open home the refusal is inert (the submit proceeds).
///
/// The sites, one row each (each row is driven on TWO closed homes: the marker alone, which is the check's own enforcer, and the host's
/// full close, marker plus read-only queue directories, which is what `closed_v2_close` leaves):
///  (a) `bb-build` enqueue, `bb-build:639`; (b) `bb-hold`, `bb-hold:98`; (c) `BB_QUEUE=0 bb-build`, `bb-build:365`.
/// Breaking inputs the rows pin: drop a site's call (its row sees rc != 77 or a ticket; on the full-close home the directory lock turns
/// a dropped call into a write error, which is rc != 77 and no refusal text); reorder the check after the ticket write (the marker-only home
/// shows a ticket); an open home that refuses (the open rows).
///
/// The rc AND the text are pinned: `refusing: closed for v2: use temper (<root>/CLOSED-V2 exists; this host takes no v1 work, delete the file to
/// reopen it)`, so a consumer that tells "closed" by rc 77 alone and an operator who reads the line both stay served.
class ClosedRefusesEveryEnqueueTest {
    private static final Path BB_BUILD = BbFixtures.OPS_BB.resolve("bb-build");
    private static final Path BB_HOLD = BbFixtures.OPS_BB.resolve("bb-hold");
    private static final int CLOSED_RC = 77;
    private static final String OWNER = "s0at";
    private static final Pattern QUEUED = Pattern.compile("queued ticket=(\\S+)");

    @TempDir
    Path dir;

    private Path home;
    private Path queue;
    private final List<String> tickets = new ArrayList<>();

    @BeforeEach
    void setUp() throws IOException {
        assumeTrue(BbFixtures.linux(), "bb-build and bb-hold need GNU tools, flock and pgrep");
        home = Files.createDirectories(dir.resolve("home"));
        queue = home.resolve("work/queue");
        for (var sub : List.of("waiting", "running", "done")) {
            Files.createDirectories(queue.resolve(sub));
        }
        Files.createFile(queue.resolve(".lock"));
    }

    @AfterEach
    void cleanUp() throws Exception {
        for (var sub : List.of("waiting", "running")) {
            queue.resolve(sub).toFile().setWritable(true);
        }
        for (var id : tickets) {
            BbFixtures.kill(BbFixtures.waiters(id));
        }
    }

    // ---- the harness -----------------------------------------------------------------------------------------------------------
    private Path checkout(String name) throws Exception {
        var co = Files.createDirectories(dir.resolve("work").resolve(OWNER + "-" + name));

        Files.writeString(co.resolve(".gitignore"), ".bb/\n");
        for (var step : List.of(List.of("init", "-q"),
                                List.of("add", "."),
                                List.of("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "c"))) {
            var git = new ArrayList<>(List.of("git", "-C", co.toString()));

            git.addAll(step);
            assertThat(BbFixtures.run(git, Map.of(), null, null).rc()).isZero();
        }

        return co;
    }

    private Map<String, String> env(Map<String, String> extra) throws IOException {
        var mvn = BbFixtures.executable(dir.resolve("stub/mvn"), "#!/bin/sh\necho stubbed \"$@\"\n");
        var env = new HashMap<String, String>();

        env.put("PATH", System.getenv("PATH"));
        env.put("HOME", home.toString());
        env.put("USER", System.getProperty("user.name"));
        env.put("BB_OWNER", OWNER);
        env.put("BB_TEST_QUEUE_ROOT", queue.toString());
        env.put("BB_TEST_PRIORITIES", dir.resolve("none-priorities").toString());
        env.put("BB_TEST_PORT_MODULES", dir.resolve("none-modules").toString());
        env.put("BB_TEST_REACTOR_PATTERN", "[n]o-such-maven-reactor");
        env.put("BB_TEST_MVN", mvn.toString());
        env.put("BB_TEST_LOADAVG", Files.writeString(dir.resolve("loadavg"), "0.00 0.00 0.00 1/100 1\n").toString());
        env.put("BB_PORT_GROUP", "0");
        env.put("BB_MAX_REACTORS", "0");   // an admitted build stays in waiting/ so its file can be read
        env.putAll(extra);

        return env;
    }

    private BbFixtures.Outcome build(Path co, Map<String, String> extra) throws Exception {
        var out = BbFixtures.run(List.of(BB_BUILD.toString(), co.toString(), "-B", "test"), env(extra), null, null);

        remember(out);

        return out;
    }

    private void remember(BbFixtures.Outcome out) {
        var matcher = QUEUED.matcher(out.stdout());

        if (matcher.find()) {
            tickets.add(matcher.group(1));
        }
    }

    private BbFixtures.Outcome hold(String name, Path ran) throws Exception {
        return BbFixtures.run(List.of(BB_HOLD.toString(), OWNER, "1", "--container", name, "--", "touch", ran.toString()), env(Map.of()), null, null);
    }

    /// A copy of bb-build and its lib next to a stub bb-build-direct that touches a marker: the BB_QUEUE=0 path.
    private Path queueOffTools(String tag, Path ranMarker) throws Exception {
        var tools = Files.createDirectories(dir.resolve("tools-" + tag));

        for (var script : List.of("bb-build", "bb-queue-lib.sh")) {
            Files.copy(BbFixtures.OPS_BB.resolve(script), tools.resolve(script));
        }
        Files.setPosixFilePermissions(tools.resolve("bb-build"), PosixFilePermissions.fromString("rwxr-xr-x"));
        BbFixtures.executable(tools.resolve("bb-build-direct"), "#!/bin/sh\ntouch '" + ranMarker + "'\n");

        return tools;
    }

    private BbFixtures.Outcome queueOff(Path tools, Path co) throws Exception {
        return BbFixtures.run(List.of(tools.resolve("bb-build").toString(), co.toString(), "-B", "install"), env(Map.of("BB_QUEUE", "0")), null, null);
    }

    /// The marker alone: the check is the only enforcer (the queue directories stay writable).
    private void markerOnly() throws IOException {
        Files.writeString(queue.resolve("CLOSED-V2"), "closed for v2\n");
    }

    /// The host's own operation: marker, record, and `waiting/` + `running/` read-only (rc 0 means locked).
    private void fullClose() throws Exception {
        var lib = BbFixtures.OPS_BB.resolve("bb-queue-lib.sh");
        var out = BbFixtures.run(List.of("bash", "-c", ". '" + lib + "'; closed_v2_close"), env(Map.of("CLOSED_V2_LOCK_WAIT", "1")), null, null);

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isZero();
        assertThat(queue.resolve("CLOSED-V2")).exists();
    }

    private List<String> files(String sub) throws IOException {
        try (Stream<Path> all = Files.list(queue.resolve(sub))) {
            return all.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private String refusal() {
        return "refusing: closed for v2: use temper (" + queue + "/CLOSED-V2 exists; this host takes no v1 work, delete the file to reopen it)";
    }

    private void assertRefused(String site, BbFixtures.Outcome out) throws IOException {
        assertThat(out.rc()).as(site + " exits 77\n" + out.stdout() + out.stderr()).isEqualTo(CLOSED_RC);
        assertThat(out.stderr()).as(site + " says why").contains(refusal());
        assertThat(out.stdout()).as(site + " queued nothing").doesNotContain("queued ticket");
        assertThat(files("waiting")).as(site + ": waiting/ is empty").isEmpty();
        assertThat(files("running")).as(site + ": running/ is empty").isEmpty();
    }

    // ---- sites (a), (b), (c) on a closed home -----------------------------------------------------------------------------------
    @Test
    void siteA_bbBuildEnqueue_exits77WithTheText_andLeavesTheQueueEmpty() throws Exception {
        for (var closing : List.of("marker", "full")) {
            setUpAgain();
            close(closing);
            var co = checkout("a-" + closing);

            assertRefused("(a) bb-build, " + closing, build(co, Map.of()));
            assertThat(co.resolve(".bb/queued")).as("no ticket id was recorded in the checkout").doesNotExist();
        }
    }

    @Test
    void siteB_bbHold_exits77WithTheText_andLeavesTheQueueEmpty() throws Exception {
        for (var closing : List.of("marker", "full")) {
            setUpAgain();
            close(closing);
            var ran = dir.resolve("ran-" + closing);

            assertRefused("(b) bb-hold, " + closing, hold("closedhold" + closing, ran));
            assertThat(ran).as("the held argv never ran").doesNotExist();
        }
    }

    @Test
    void siteC_queueOffDirectPath_exits77WithTheText_andBbBuildDirectNeverRuns() throws Exception {
        for (var closing : List.of("marker", "full")) {
            setUpAgain();
            close(closing);
            var ran = dir.resolve("direct-ran-" + closing);
            var tools = queueOffTools(closing, ran);
            var co = checkout("c-" + closing);
            var ticket = Files.writeString(Files.createDirectories(co.resolve(".bb")).resolve("ticket"), "older-run\n");

            assertRefused("(c) BB_QUEUE=0 bb-build, " + closing, queueOff(tools, co));
            assertThat(ran).as("bb-build-direct never ran").doesNotExist();
            assertThat(ticket).as("the refusal comes before the checkout is touched").hasContent("older-run");
        }
    }

    /// bb-submit is the Mac's entrance to site (a): the same refusal reaches it through ssh (here a stub that runs the remote command locally).
    @Test
    void siteA_viaBbSubmit_exits77WithTheText_andLeavesTheQueueEmpty() throws Exception {
        close("full");
        var run = submit();

        assertThat(run.rc()).as(run.out() + run.err()).isEqualTo(CLOSED_RC);
        assertThat(run.out() + run.err()).contains(refusal());
        assertThat(files("waiting")).isEmpty();
        assertThat(files("running")).isEmpty();
    }

    // ---- a pre-S0A copy -----------------------------------------------------------------------------------------------------------
    /// The pre-S0A bb-build has no closed_v2: on a fully closed home its ticket write meets the read-only `waiting/` and fails; nothing lands.
    @Test
    void preS0aBbBuild_onAFullyClosedHome_failsItsTicketWrite_andWaitingStaysEmpty() throws Exception {
        assertThat(BbFixtures.run(List.of("id", "-u"), Map.of(), null, null).stdout().trim())
            .as("a root user ignores directory modes: this row would prove nothing").isNotEqualTo("0");
        var tools = Files.createDirectories(dir.resolve("pres0a-tools"));
        var pins = Files.readString(BbFixtures.OPS_BB.resolve("install-bb-fields.sh"));

        for (var file : List.of(List.of("bb-build", "BB_BUILD_PRES0A"), List.of("bb-queue-lib.sh", "BB_LIB_PRES0A"))) {
            var pin = Pattern.compile("readonly " + file.get(1) + "=([0-9a-f]{32})").matcher(pins);

            assertThat(pin.find()).as(file.get(1) + " is pinned").isTrue();
            try (var in = ClosedRefusesEveryEnqueueTest.class.getResourceAsStream("/bb/" + file.get(0) + ".pres0a.prev")) {
                assertThat(in).as("resource " + file.get(0)).isNotNull();
                var copy = tools.resolve(file.get(0));

                Files.write(copy, in.readAllBytes());
                assertThat(BbFixtures.md5(copy)).as(file.get(0) + " is the pre-S0A file").isEqualTo(pin.group(1));
                Files.setPosixFilePermissions(copy, PosixFilePermissions.fromString("rwxr-xr-x"));
            }
        }
        fullClose();
        var co = checkout("old");
        var out = BbFixtures.run(List.of(tools.resolve("bb-build").toString(), co.toString(), "-B", "test"), env(Map.of()), null, null);

        remember(out);
        assertThat(out.rc()).as("the pre-S0A bb-build must not succeed\n" + out.stdout() + out.stderr()).isNotZero();
        assertThat(out.stdout()).doesNotContain("queued ticket");
        assertThat(files("waiting")).as("the ticket write failed: waiting/ is empty").isEmpty();
        assertThat(files("running")).isEmpty();
    }

    // ---- on an open home the refusal is inert ------------------------------------------------------------------------------------
    @Test
    void openHome_siteA_queuesTheTicket_withNoRefusal() throws Exception {
        var out = build(checkout("open-a"), Map.of());

        assertThat(out.rc()).as(out.stderr()).isZero();
        assertThat(out.stderr()).doesNotContain("closed for v2");
        assertThat(out.stdout()).contains("queued ticket=");
        assertThat(files("waiting")).hasSize(1);
    }

    @Test
    void openHome_siteB_grantsAndRunsItsArgv() throws Exception {
        var ran = dir.resolve("open-ran");
        var out = hold("openhold", ran);

        assertThat(out.stderr()).doesNotContain("closed for v2").contains("granted ");
        assertThat(ran).as("the held argv ran: the ticket was granted").exists();
    }

    @Test
    void openHome_siteC_runsBbBuildDirect() throws Exception {
        var ran = dir.resolve("open-direct-ran");
        var out = queueOff(queueOffTools("open", ran), checkout("open-c"));

        assertThat(out.rc()).as(out.stdout() + out.stderr()).isZero();
        assertThat(out.stderr()).doesNotContain("closed for v2");
        assertThat(ran).as("bb-build-direct ran").exists();
    }

    @Test
    void openHome_bbSubmit_proceeds() throws Exception {
        var run = submit();

        assertThat(run.rc()).as(run.out() + run.err()).isZero();
        assertThat(run.out() + run.err()).doesNotContain("closed for v2");
        assertThat(run.out()).contains("queued ticket=");
        var matcher = QUEUED.matcher(run.out());

        if (matcher.find()) {
            tickets.add(matcher.group(1));
        }
        assertThat(files("waiting")).hasSize(1);
    }

    // ---- plumbing -----------------------------------------------------------------------------------------------------------------
    private void close(String closing) throws Exception {
        if (closing.equals("marker")) {
            markerOnly();
        } else {
            fullClose();
        }
    }

    /// The loop rows run each site on a fresh home: undo the previous iteration's close and clear its leftovers.
    private void setUpAgain() throws IOException {
        for (var sub : List.of("waiting", "running")) {
            queue.resolve(sub).toFile().setWritable(true);
        }
        Files.deleteIfExists(queue.resolve("CLOSED-V2"));
        Files.deleteIfExists(queue.resolve("CLOSED-V2.modes"));
    }

    private MacScripts.Result submit() throws Exception {
        var co = checkout("submit");
        var bin = Files.createDirectories(dir.resolve("bin"));

        Files.createSymbolicLink(home.resolve("tools"), BbFixtures.OPS_BB);
        Files.createDirectories(home.resolve("work/co"));
        Files.move(co, home.resolve("work/co").resolve(co.getFileName()));
        // the ssh stub runs the remote command here, with this test's HOME as the remote home
        MacScripts.executable(bin.resolve("ssh"), "for last; do :; done\nexec bash -c \"$last\"\n");
        MacScripts.executable(bin.resolve("ps-plain"), "case \"$*\" in\n  *-A*) ;;\n  *ppid=,comm=*) echo '1 bash' ;;\nesac\n");

        var remote = new HashMap<>(env(Map.of("PATH", bin + ":" + System.getenv("PATH"), "BB_SSH_KEY", dir.resolve("key").toString(), "TEMPER_MAC_PS", bin.resolve("ps-plain").toString())));

        return MacScripts.run(List.of("bash", MacScripts.SUBMIT.toString(), "builder@192.0.2.10", "~/work/co/" + co.getFileName(), "-B", "test"),
                              remote,
                              dir);
    }
}
