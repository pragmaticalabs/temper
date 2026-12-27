package org.pragmatica.temper.v2.cli;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.DiskReportFiles;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;

import static org.assertj.core.api.Assertions.assertThat;

/// C-S5M-VERBS, after the source bundle WP made `build` and `exec` live and the log route made `log` live (C-LOGLANE): the CLI refuses exactly one invocation, `lane --close`, with exit 30 and a
/// reason that names it, and a second cannot join silently. A refusal is a well-formed invocation that ends 30 without asking
/// the controller anything; the table holds a well-formed invocation of every verb the synopsis names, so a verb added to the
/// synopsis without a row, or a verb that starts refusing, turns this red.
class RefusingVerbsTest {
    private static final Set<String> REFUSED = Set.of("lane --close");
    private static final Pattern SYNOPSIS_VERBS = Pattern.compile("<([a-z|]+)>");

    private final List<String> asked = new ArrayList<>();
    private String mutateHead = "0".repeat(40);

    @Test
    void exactlyOneInvocationIsRefused_andEachNamesItsReason() {
        var refused = new TreeSet<String>();

        wellFormed().forEach((label, args) -> collectRefusal(refused, label, args));

        assertThat(refused).containsExactlyInAnyOrderElementsOf(REFUSED);
    }

    @Test
    void everyRefusal_endsOnUsage_andNamesItselfInItsReason() {
        REFUSED.forEach(label -> assertRefusal(label, wellFormed().get(label)));
    }

    @Test
    void theTableCoversEveryVerbTheSynopsisNames() {
        var matcher = SYNOPSIS_VERBS.matcher(Cli.SYNOPSIS);

        assertThat(matcher.find()).isTrue();

        var named = Set.of(matcher.group(1).split("\\|"));
        var covered = new TreeSet<String>();

        wellFormed().keySet().forEach(label -> covered.add(label.split(" ")[0]));

        assertThat(covered).containsExactlyInAnyOrderElementsOf(named);
    }

    private void collectRefusal(Set<String> refused, String label, List<String> args) {
        asked.clear();

        var answer = Cli.run(args, Result.success(env()));

        if (answer.code() == Cli.USAGE && asked.isEmpty()) {
            refused.add(label);
        }
    }

    private void assertRefusal(String label, List<String> args) {
        asked.clear();

        var answer = Cli.run(args, Result.success(env()));

        assertThat(answer.code()).as(label).isEqualTo(30);
        assertThat(asked).as(label).isEmpty();
        assertThat(answer.err()).as(label).startsWith(label + ":");
    }

    private Map<String, List<String>> wellFormed() {
        var table = new LinkedHashMap<String, List<String>>();

        table.put("build", List.of("build", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--full-reason", "CI cannot run it", "--", "verify"));
        var mutate = mutateRow();

        table.put("mutate", mutate);
        table.put("script", scriptRow(mutate.get(mutate.indexOf("--src") + 1)));
        table.put("exec", List.of("exec", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "true"));
        table.put("wait", List.of("wait", "ticket:t10000000000", "--deadline", "1", "--result", "r.json"));
        table.put("show", List.of("show", "t10000000000"));
        table.put("log", List.of("log", "t10000000000"));
        table.put("reports", List.of("reports", "t10000000000"));
        table.put("fetch", List.of("fetch", "t10000000000", "fetched-nothing"));
        table.put("cancel", List.of("cancel", "t10000000000", "--lane", "lane-a"));
        table.put("queue", List.of("queue"));
        table.put("hosts", List.of("hosts"));
        table.put("alarms", List.of("alarms"));
        table.put("lane", List.of("lane", "lane-a"));
        table.put("admin", List.of("admin", "booking", "shadow"));
        table.put("admin overbook", List.of("admin", "overbook", "host-a", "150", "6"));
        table.put("builder", List.of("builder", "open", "host-a", "--wait", "1", "--src", "work", "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4",
                                     "--full-reason", "CI cannot run it", "--", "verify"));
        // needs no controller; here no repository reader is wired, so it ends in its own exit 2, not the usage refusal
        table.put("prove", List.of("prove", "work", "--plan"));
        table.put("lane --close", List.of("lane", "lane-a", "--close"));
        return table;
    }

    /// A well-formed `script`: its file is one the commit of the `mutate` row's repository holds, since the bundle of this test names that commit.
    private static List<String> scriptRow(String work) {
        return List.of("script", "--src", work, "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", ".temper/mutants.json");
    }

    /// A well-formed `mutate`: its definitions file is the one `.temper/mutants.json` of a source directory that exists (the CLI reads it before it asks anything).
    private List<String> mutateRow() {
        try {
            var work = Files.createTempDirectory("refusing-verbs-mutate").resolve("work");
            var file = work.resolve(".temper/mutants.json");

            Files.createDirectories(file.getParent());
            Files.writeString(file, "{\"mutants\":[{\"id\":\"m1\",\"file\":\"A.java\",\"old_text\":\"a\",\"new_text\":\"b\",\"expect\":[\"RedTest\"]}]}");

            mutateHead = FixtureRepo.commitAll(work, "m");

            return List.of("mutate", "--src", work.toString(), "--spec", file.toString(), "--repo", "o/r", "--lane", "lane-a", "--deadline", "30", "--mem", "4", "--", "verify");
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }


    /// Every controller touch is recorded; every read fails with a plain cause, so a `wait` ends (unreachable) instead of
    /// looping, and the clock moves an hour per look.
    private Env env() {
        return Env.env(new Recording(asked),
                       new Reads() {
                           @Override
                           public Result<TicketReading> ticket(String ticketId) {
                               return failed("ticket " + ticketId);
                           }

                           @Override
                           public Result<List<String>> alarms() {
                               return failed("alarms");
                           }

                           private <T> Result<T> failed(String call) {
                               asked.add(call);

                               return Causes.cause(call).result();
                           }
                       },
                       hourlyClock(),
                       _ -> Unit.unit(),
                       Option::none,
                       (_, _) -> Result.success(Unit.unit()),
                       WorkingSources.bundling(Sources.Bundle.bundle(mutateHead, new byte[0])),
                       ProtocolSubmitCodec.PROTOCOL)
                  .withFiles(DiskReportFiles.DISK);
    }

    private static InstantSource hourlyClock() {
        var now = new Instant[]{Instant.parse("2026-12-05T10:00:00Z")};

        return () -> now[0] = now[0].plus(Duration.ofHours(1));
    }

    private record Recording(List<String> asked) implements Wire {
        @Override
        public Result<String> show(String ticketId) {
            return said("show");
        }

        @Override
        public Result<String> queue(Option<String> host, Option<String> state, Option<String> since) {
            return said("queue");
        }

        @Override
        public Result<String> lane(String lane) {
            return said("lane");
        }

        @Override
        public Result<String> hosts() {
            return said("hosts");
        }

        @Override
        public Result<String> alarmsServed() {
            return said("alarms");
        }

        @Override
        public Result<String> reports(String ticketId) {
            throw new AssertionError("no reports are read here");
        }

        @Override
        public Result<String> log(String ticketId) {
            return said("log");
        }

        @Override
        public Result<String> booking(String mode, String cause) {
            return said("booking");
        }

        @Override
        public Result<String> smallSlot(String host, String set, String cause) {
            return said("small-slot");
        }

        @Override
        public Result<String> memoryLimit(String host, String gib, String cause) {
            return said("memory-limit");
        }

        @Override
        public Result<String> repos() {
            return said("repos");
        }

        @Override
        public Result<String> addRepo(String name, String url, String cause) {
            return said("repo-add");
        }

        @Override
        public Result<String> removeRepo(String name, String cause) {
            return said("repo-remove");
        }

        @Override
        public Result<String> overbook(String host, String percent, Option<String> jobs, String cause) {
            return said("overbook");
        }

        @Override
        public Result<String> cancel(String ticketId, String lane) {
            return said("cancel");
        }

        @Override
        public Result<String> upload(byte[] bundle) {
            return said("upload");
        }

        @Override
        public Result<String> submit(String body) {
            return said("submit");
        }

        private Result<String> said(String call) {
            asked.add(call);

            return Result.success(call);
        }
    }
}
