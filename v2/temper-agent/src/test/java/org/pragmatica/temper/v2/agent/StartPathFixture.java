package org.pragmatica.temper.v2.agent;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.UnaryOperator;

import com.sun.net.httpserver.HttpServer;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.adapter.AgentSeams;
import org.pragmatica.temper.v2.agent.adapter.BookStores;
import org.pragmatica.temper.v2.agent.adapter.HostClock;
import org.pragmatica.temper.v2.agent.adapter.HttpRecordTransport;
import org.pragmatica.temper.v2.agent.adapter.HttpSourceFetch;
import org.pragmatica.temper.v2.agent.adapter.JobSources;
import org.pragmatica.temper.v2.agent.adapter.MirrorCare;
import org.pragmatica.temper.v2.agent.book.BookPaths;
import org.pragmatica.temper.v2.agent.entry.AgentKey;
import org.pragmatica.temper.v2.agent.entry.PollLoop;
import org.pragmatica.temper.v2.agent.seam.CommandOutput;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.protocol.poll.PollBody;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.verdict.VerdictRules;

import static org.assertj.core.api.Assertions.assertThat;

/// The START path of a job, driven through the production wiring (C-SSTART-B2-SOURCE): the controller is a real loopback server that serves the source bundle
/// (so the production `HttpSourceFetch` is what fetches it), git is a script (the fake the brief allows: every call recorded, one call may be held at a gate so a
/// prepare is as slow as the test says), and the unit's `systemd-run` and `show` are the host fixture's. What a test reads is what the agent left: the unit's argv, the
/// ticket's files, the record and the poll bodies.
final class StartPathFixture implements AutoCloseable {
    static final TicketId ID = SealFixture.TICKET;
    static final byte[] BUNDLE = "a source bundle".getBytes(StandardCharsets.UTF_8);
    static final String SOURCE = sha256(BUNDLE);
    /// The answers a loop holds: one per poll, enough for a test that polls every 50 ms for seconds.
    private static final int POLLS = 600;
    static final String HEAD = "a".repeat(40);
    private static final String UNIT_SHOW = UnitShowFixture.adoptable(StopFixture.INVOCATION, StopFixture.CGROUP);
    /// How long the wrapper keeps reading the state of a prepare before it gives up (longer than any wait on it).
    private static final long PREPARE_BOUND = 60;
    private static final String PREREQUISITES = "error: Repository lacks these prerequisite commits:\nerror: " + "b".repeat(40) + " \n";

    /// Every git call (the arguments after `-C <dir>`), and every `systemd-run` line, in order.
    final List<String> git = new CopyOnWriteArrayList<>();
    final List<String> started = new CopyOnWriteArrayList<>();
    /// Every `systemctl stop` of a unit, in order.
    final List<String> stops = new CopyOnWriteArrayList<>();
    /// What the unit's `show` answers instead of what the host holds (not loaded before `systemd-run`, running after it).
    private volatile String shown = "";
    /// The next `show` of the unit after `systemd-run` fails, this many times.
    private volatile int showFails;
    /// The unit whose `show` ends in an `Error`, not in an answer.
    private volatile String crashing = "";
    /// The first git call waits here when a test holds it; `entered` counts down when one has reached the gate.
    final CountDownLatch entered = new CountDownLatch(1);
    /// The source step of `wiringObservingEnd`: counts down when the prepare of the ticket has ended.
    private volatile EndedPreparations observed;
    private final CountedPrepares prepares = new CountedPrepares();
    private volatile CountDownLatch gate = new CountDownLatch(0);
    /// A record `PUT` waits here when a test hangs the uploads; `recordEntered` counts down when one has reached the controller.
    final CountDownLatch recordEntered = new CountDownLatch(1);
    private volatile CountDownLatch recordGate = new CountDownLatch(0);
    /// Counts down when a git call that waits at the gate is interrupted (the prepare it belongs to was cancelled).
    final CountDownLatch interrupted = new CountDownLatch(1);
    private volatile String brokenVerb = "";
    private volatile org.pragmatica.lang.Cause brokenCause;
    /// How many `bundle verify` calls answer that the mirror lacks the base, before one succeeds.
    private volatile int verifyMisses;
    /// `git cat-file` answers that the commit is not in the mirror (a sha source must then fetch it).
    private volatile boolean commitAbsent;
    /// What `git ls-tree` prints for the file of a script ticket (#550): nothing, unless a test says so.
    private volatile String listed = "";
    private volatile byte[] served = BUNDLE;
    private volatile int status = 200;
    private final HttpServer controller;
    private final SealFixture host;

    StartPathFixture(Path root) throws IOException {
        this.host = SealFixture.of(root, UNIT_SHOW);
        this.controller = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        controller.createContext("/agent/v1/sources/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(status, status == 200 ? served.length : -1);
            if (status == 200) {
                exchange.getResponseBody().write(served);
            }
            exchange.close();
        });
        controller.createContext("/agent/v1/records/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            recordEntered.countDown();
            awaitRecords();
            exchange.sendResponseHeaders(409, -1);
            exchange.close();
        });
        controller.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        controller.start();
    }

    /// The controller holds every record `PUT` until `releaseRecords` (a hung upload), and answers `409` after it.
    StartPathFixture hangingRecords() {
        recordGate = new CountDownLatch(1);
        return this;
    }

    void releaseRecords() {
        recordGate.countDown();
    }

    private void awaitRecords() {
        try {
            recordGate.await(120, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /// The controller serves other bytes under the name (a blob that is not the one named).
    StartPathFixture serving(byte[] other) {
        served = other;
        return this;
    }

    /// The mirror does not hold the commit the spec names: `git cat-file -e` exits 1.
    StartPathFixture withoutTheCommit() {
        commitAbsent = true;
        return this;
    }

    /// The commit's entry at the script's path is `entry` (the words of `git ls-tree -z`).
    StartPathFixture listing(String entry) {
        listed = entry;
        return this;
    }

    /// The controller does not hold the bundle.
    StartPathFixture missing() {
        status = 404;
        return this;
    }

    /// The first git call is held until `release`.
    StartPathFixture holding() {
        gate = new CountDownLatch(1);
        return this;
    }

    /// Every git call whose arguments start with `verb` fails to RUN with `cause` (a deadline, an IO error): the runner's failure, not a git answer.
    StartPathFixture failing(String verb, org.pragmatica.lang.Cause cause) {
        brokenVerb = verb;
        brokenCause = cause;
        return this;
    }

    void release() {
        gate.countDown();
    }

    /// The first `misses` verifications of the bundle answer that the mirror lacks its base.
    StartPathFixture lackingBase(int misses) {
        verifyMisses = misses;
        return this;
    }

    String controllerUrl() {
        return "http://127.0.0.1:" + controller.getAddress().getPort();
    }

    Path root() {
        return host.root();
    }

    ProductionWiringFixture wiring(Path state) throws IOException {
        return mirrored(new ProductionWiringFixture(state, this::run, host.root(), controllerUrl()));
    }

    /// The wiring whose source step is the production `JobSources`, built as `AgentMain` builds it (same fetch, mirror and workspace directories, deadline, clock) and wrapped
    /// so that `prepareEnded` can wait for the end of the prepare itself.
    ProductionWiringFixture wiringObservingEnd(Path state) throws IOException {
        var host = this.host.root();
        var key = AgentKey.agentKey(EntryFixtures.KEY_VALUE).unwrap();
        var fetch = HttpSourceFetch.httpSourceFetch(HttpClient.newBuilder().connectTimeout(HttpRecordTransport.TIMEOUT).build(), URI.create(controllerUrl()), key);
        var jobSources = JobSources.jobSources(fetch, this::run, MirrorCare.untouched(),
                                               host.resolve("state/mirror"), host.resolve("state/ws"), host.resolve("state/jobs"), AgentSeams.PREPARE_DEADLINE, HostClock.system(),
                                               Executors.newSingleThreadExecutor());

        observed = new EndedPreparations(jobSources, Duration.ofSeconds(PREPARE_BOUND));
        return mirrored(new ProductionWiringFixture(state, this::run, host, controllerUrl(), observed));
    }

    /// The wiring whose source step is the production `JobSources` with the prepare deadline `deadline`, its prepares run on a `CountedPrepares` executor: a test then
    /// waits on the thread of a cancelled prepare having ended (`cancelledPrepareEnded`) and counts the prepares begun (`preparesBegun`), instead of sleeping.
    ProductionWiringFixture wiringCountingPrepares(Path state, Duration deadline) throws IOException {
        var host = this.host.root();
        var key = AgentKey.agentKey(EntryFixtures.KEY_VALUE).unwrap();
        var fetch = HttpSourceFetch.httpSourceFetch(HttpClient.newBuilder().connectTimeout(HttpRecordTransport.TIMEOUT).build(), URI.create(controllerUrl()), key);
        var jobSources = JobSources.jobSources(fetch, this::run, MirrorCare.untouched(),
                                               host.resolve("state/mirror"), host.resolve("state/ws"), host.resolve("state/jobs"), deadline, HostClock.system(), prepares);

        return mirrored(new ProductionWiringFixture(state, this::run, host, controllerUrl(), jobSources));
    }

    /// True once the thread of the first prepare has left its task (a cancelled prepare ends only when its last git call has returned), within `seconds`.
    boolean cancelledPrepareEnded(int seconds) throws InterruptedException {
        return prepares.ended.await(seconds, TimeUnit.SECONDS);
    }

    /// How many prepares were handed to the executor: counted on the poll thread inside `begin`, so a prepare begun by a poll is counted when that poll returns.
    int preparesBegun() {
        return prepares.begun.get();
    }

    /// True once the prepare of the ticket has ended (made or failed), within `seconds`; only after `wiringObservingEnd`.
    boolean prepareEnded(int seconds) throws InterruptedException {
        return observed.ended.await(seconds, TimeUnit.SECONDS);
    }

    ProductionWiringFixture wiring(Path state, UnaryOperator<AgentSeams> shaped) throws IOException {
        return mirrored(new ProductionWiringFixture(state, this::run, host.root(), controllerUrl(), shaped));
    }

    ProductionWiringFixture wiring(Path state, Duration prepareDeadline) throws IOException {
        return mirrored(new ProductionWiringFixture(state, this::run, host.root(), controllerUrl(), prepareDeadline));
    }

    /// The host's mirror of the spec's repo is there (the REQUIRED row `SourceMirror.provisioned`: the host's seed step makes it; git itself is the script).
    private static ProductionWiringFixture mirrored(ProductionWiringFixture wiring) throws IOException {
        Files.createDirectories(wiring.state().resolve("mirror").resolve("pragmaticalabs").resolve("temper.git"));
        return wiring;
    }

    long calls(String verb) {
        return git.stream().filter(call -> call.startsWith(verb)).count();
    }

    long mirrorFetches() {
        return git.stream().filter(call -> call.startsWith("fetch") && call.endsWith(" origin")).count();
    }

    private Result<CommandOutput> run(List<String> argv) {
        var line = String.join(" ", argv);

        if (line.contains("systemd-run")) {
            var taken = !started.isEmpty();

            started.add(line);
            return Result.success(CommandOutput.commandOutput(taken ? 1 : 0, ""));
        }
        if (argv.contains(crashing)) {
            throw new StackOverflowError("a read that breaks");
        }
        if (argv.contains(StopFixture.NAME)) {
            return unit(argv);
        }
        if (argv.contains("temper-git.slice")) {
            return Result.success(CommandOutput.commandOutput(0, argv.contains("show") ? "ActiveState=inactive\nTasksCurrent=[not set]\n" : ""));
        }
        return argv.contains("-C")
               ? gitCall(argv.subList(argv.indexOf("-C") + 2, argv.size()))
               : host.runner().run(argv);
    }

    private Result<CommandOutput> unit(List<String> argv) {
        if (!argv.contains("show")) {
            stops.add(String.join(" ", argv));
            return Result.success(CommandOutput.commandOutput(0, ""));
        }
        if (showFails > 0 && !started.isEmpty()) {
            showFails--;
            return Result.success(CommandOutput.commandOutput(1, "Failed to connect to bus\n"));
        }
        var held = started.isEmpty() ? "LoadState=not-found\n" : UNIT_SHOW;

        return Result.success(CommandOutput.commandOutput(0, shown.isEmpty() ? held : shown));
    }

    /// The unit's `show` from now on is this text; an empty one is what the host holds again.
    void showing(String text) {
        shown = text;
    }

    void crashingShowsOf(TicketId id) {
        crashing = "temper-job-" + id.value();
    }

    void failingShows(int times) {
        showFails = times;
    }

    private Result<CommandOutput> gitCall(List<String> args) {
        var call = String.join(" ", args);

        git.add(call);
        entered.countDown();
        awaitGate();
        return !brokenVerb.isEmpty() && call.startsWith(brokenVerb)
               ? brokenCause.<CommandOutput> result()
               : Result.success(answer(call));
    }

    private void awaitGate() {
        try {
            gate.await(60, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            interrupted.countDown();
            Thread.currentThread().interrupt();
        }
    }

    private CommandOutput answer(String call) {
        return switch (call.split(" ")[0]) {
            case "bundle" -> bundle(call);
            case "rev-parse" -> CommandOutput.commandOutput(0, HEAD + "\n");
            case "--literal-pathspecs" -> CommandOutput.commandOutput(0, listed);
            case "cat-file" -> CommandOutput.commandOutput(commitAbsent ? 1 : 0, "");
            default -> CommandOutput.commandOutput(0, "");
        };
    }

    private CommandOutput bundle(String call) {
        return call.startsWith("bundle list-heads")
               ? CommandOutput.commandOutput(0, HEAD + " HEAD\n")
               : verified();
    }

    private CommandOutput verified() {
        return calls("bundle verify") <= verifyMisses
               ? CommandOutput.commandOutput(1, PREREQUISITES)
               : CommandOutput.commandOutput(0, "ok\n");
    }

    /// The loop over the production wiring that answers `running[] = {ID}` on every poll, and the bodies it sent.
    PollLoop loop(ProductionWiringFixture wiring, Path quiet, List<PollBody> sent) {
        return wiring.loopSending(WiredFixture.quiet(quiet), sent, Collections.nCopies(POLLS, ProductionWiringFixture.running(List.of(ID))));
    }

    /// One poll, which must return within `seconds` whatever a prepare is doing (the poll never waits for one).
    static void pollsOnTime(PollLoop loop, int seconds) {
        assertThat(CompletableFuture.supplyAsync(() -> loop.pollOnce().isSuccess())).as("the poll returns on time, while a prepare may still be running").succeedsWithin(Duration.ofSeconds(seconds)).isEqualTo(true);
    }

    /// Polls until `done` holds, at most `seconds`; true when it did.
    static boolean pollsUntil(PollLoop loop, BooleanSupplier done, int seconds) throws InterruptedException {
        var until = System.nanoTime() + Duration.ofSeconds(seconds).toNanos();

        while (!done.getAsBoolean() && System.nanoTime() < until) {
            loop.pollOnce().unwrap();
            Thread.sleep(50);
        }
        return done.getAsBoolean();
    }

    static TicketRecord recordOf(ProductionWiringFixture wiring) throws IOException {
        return BookStores.MAPPER.readString(Files.readString(wiring.ticket(ID).resolve(BookPaths.SEALED)), TicketRecord.class).unwrap();
    }

    static String verdictOf(TicketRecord record) {
        return VerdictRules.verdict(record).unwrap().text();
    }

    static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        gate.countDown();
        recordGate.countDown();
        prepares.shutdownNow();
        controller.stop(0);
    }
}
