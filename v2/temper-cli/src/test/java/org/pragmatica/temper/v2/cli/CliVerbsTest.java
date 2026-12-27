package org.pragmatica.temper.v2.cli;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.wait.Parent;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.TicketReading;
import org.pragmatica.temper.v2.protocol.verdict.Verdict;

import static org.assertj.core.api.Assertions.assertThat;

/// Every verb of S5 is dispatched: each of `show`, `queue`, `hosts`, `alarms`, `lane`, `log` and `cancel` reaches its one controller
/// route through the wire and prints the body as served; a verb that needs a controller and has none refuses with the configuration's own code.
class CliVerbsTest {
    private final List<String> calls = new ArrayList<>();

    private Env env() {
        return Env.env(new Recording(calls),
                       new Reads() {
                           @Override
                           public Result<TicketReading> ticket(String ticketId) {
                               throw new AssertionError("a plain verb never polls");
                           }

                           @Override
                           public Result<List<String>> alarms() {
                               throw new AssertionError("a plain verb never polls");
                           }
                       },
                       () -> Instant.parse("2026-12-05T10:00:00Z"),
                       _ -> Unit.unit(),
                       Option::none,
                       (_, _) -> Result.success(Unit.unit()),
                       (_, _) -> {
                           throw new AssertionError("a plain verb bundles nothing");
                       },
                       ProtocolSubmitCodec.PROTOCOL);
    }

    private Cli.Answer run(String... args) {
        return Cli.run(List.of(args), Result.success(env()));
    }

    @Test
    void show_namesTheTicket_readsItsRouteAndPrintsTheBody() {
        var answer = run("show", "t10000000000", "--json");

        assertThat(answer.code()).isZero();
        assertThat(answer.out()).isEqualTo("show t10000000000\n");
        assertThat(calls).containsExactly("show t10000000000");
    }

    @Test
    void show_withoutATicket_isUsage() {
        assertThat(run("show").code()).isEqualTo(30);
        assertThat(calls).isEmpty();
    }

    @Test
    void queue_withAHost_passesTheHost() {
        assertThat(run("queue", "--host", "bigboy", "--all").out()).isEqualTo("queue bigboy - -\n");
        assertThat(run("queue", "--all").out()).isEqualTo("queue - - -\n");
    }

    @Test
    void hosts_andAlarms_readTheirRoutes() {
        assertThat(run("hosts").out()).isEqualTo("hosts\n");
        assertThat(run("alarms", "--json").out()).isEqualTo("alarms\n");
    }

    @Test
    void lane_listsTheLane_andRefusesClosingWhichHasNoRoute() {
        assertThat(run("lane", "lane-a").out()).isEqualTo("lane lane-a\n");

        var closing = run("lane", "lane-a", "--close");

        assertThat(closing.code()).isEqualTo(30);
        assertThat(closing.err()).contains("no close route");
    }

    @Test
    void adminBooking_sendsTheMode_andTheCauseOursUnlessGiven() {
        assertThat(run("admin", "booking").code()).isEqualTo(30);
        assertThat(run("admin", "prio", "on").code()).isEqualTo(30);
        assertThat(run("admin", "booking", "on").out()).startsWith("booking on ours");
        assertThat(run("admin", "booking", "off", "--cause", "product").out()).startsWith("booking off product");
    }

    /// O-1224: a forgotten value is a usage refusal here, never a call that could be read as `off`.
    @Test
    void adminOverbook_sendsThePair_orOff_andNothingHalf() {
        assertThat(run("admin", "overbook", "host-a", "150", "6").out()).isEqualTo("overbook host-a 150 6 ours\n");
        assertThat(run("admin", "overbook", "host-a", "off", "--cause", "product").out()).isEqualTo("overbook host-a off product\n");
        assertThat(run("admin", "overbook").code()).isEqualTo(30);
        assertThat(run("admin", "overbook", "host-a").code()).isEqualTo(30);
        assertThat(run("admin", "overbook", "host-a", "150").code()).isEqualTo(30);
        assertThat(run("admin", "overbook", "host-a", "off", "6").code()).isEqualTo(30);
        assertThat(run("admin", "overbook", "host-a", "150", "6", "7").code()).isEqualTo(30);
        assertThat(run("admin", "overbook", "host-a").err()).contains("overbook <host> <percent> <jobs>", "overbook <host> off", "booking <off|shadow|on>");
    }

    @Test
    void adminSmallSlot_sendsOnOrOff_andNothingElse() {
        assertThat(run("admin", "small-slot", "host-a", "on").out()).isEqualTo("small-slot host-a on ours\n");
        assertThat(run("admin", "small-slot", "host-a", "off", "--cause", "product").out()).isEqualTo("small-slot host-a off product\n");
        assertThat(run("admin", "small-slot", "host-a").code()).isEqualTo(30);
        assertThat(run("admin", "small-slot", "host-a", "yes").code()).isEqualTo(30);
    }

    @Test
    void adminMemoryLimit_sendsTheHostAndTheLimit() {
        assertThat(run("admin", "memory-limit", "host-a", "64").out()).isEqualTo("memory-limit host-a 64 ours\n");
        assertThat(run("admin", "memory-limit", "host-a", "off", "--cause", "product").out()).isEqualTo("memory-limit host-a off product\n");
        assertThat(run("admin", "memory-limit", "host-a").code()).isEqualTo(30);
    }

    @Test
    void adminRepo_listsAddsAndRemoves_andGithubIsTheAddressNobodyTypes() {
        assertThat(run("admin", "repo").out()).isEqualTo("repos\n");
        assertThat(run("admin", "repo", "add", "acme/tool").out()).isEqualTo("repo-add acme/tool https://github.com/acme/tool.git ours\n");
        assertThat(run("admin", "repo", "add", "acme/tool", "https://git.example.org/acme/tool.git").out())
            .isEqualTo("repo-add acme/tool https://git.example.org/acme/tool.git ours\n");
        assertThat(run("admin", "repo", "remove", "acme/tool").out()).isEqualTo("repo-remove acme/tool ours\n");
        assertThat(run("admin", "repo", "remove", "acme/tool", "https://git.example.org/acme/tool.git").code()).isEqualTo(30);
        assertThat(run("admin", "repo", "rename", "acme/tool").code()).isEqualTo(30);
    }

    @Test
    void cancel_needsTheLane_andSendsIt() {
        assertThat(run("cancel", "t10000000000").code()).isEqualTo(30);
        assertThat(run("cancel", "t10000000000", "--lane", "lane-a").out()).isEqualTo("cancel t10000000000 lane-a\n");
    }

    @Test
    void buildAndExecWithoutASource_areUsageNamingIt() {
        assertThat(run("build").code()).isEqualTo(30);
        assertThat(run("build").err()).contains("--src");
        assertThat(run("exec").err()).contains("--src");
        assertThat(calls).isEmpty();
    }

    @Test
    void log_namesTheTicket_readsItsRouteAndPrintsTheBody() {
        assertThat(run("log", "t-1").out()).isEqualTo("log t-1");
        assertThat(run("log").code()).isEqualTo(30);
        assertThat(calls).containsExactly("log t-1");
    }

    @Test
    void wait_withoutADeadlineOrAResultFileOrWithAPrSubject_isUsage() {
        assertThat(run("wait", "ticket:t10000000000", "--result", "r.json").err()).contains("--deadline");
        assertThat(run("wait", "ticket:t10000000000", "--deadline", "1").err()).contains("--result");
        assertThat(run("wait", "pr:5", "--deadline", "1", "--result", "r.json").err()).contains("pr:5");
        assertThat(run("wait", "--deadline", "1", "--result", "r.json").code()).isEqualTo(30);
        assertThat(run("wait", "ticket:t10000000000", "--deadline", "0", "--result", "r.json").code()).isEqualTo(30);
    }

    @Test
    void wait_withABareId_readsThatTicketAndEndsWithItsVerdict() {
        var read = new ArrayList<String>();
        var answer = waiting(read, Option.some(Verdict.Passed.passed()), "t10000000000");

        assertThat(answer.code()).as(answer.err()).isZero();
        assertThat(read).containsExactly("t10000000000");
    }

    @Test
    void wait_pastItsDeadline_is20() {
        var answer = waiting(new ArrayList<>(), Option.none(), "t10000000000");

        assertThat(answer.code()).as(answer.err()).isEqualTo(20);
    }

    @Test
    void wait_calledWrongly_is30BeforeAnyRead_andSaysWaitingAgainWillNotHelp() {
        var wrong = List.of(List.of("wait", "--deadline", "1", "--result", "r.json"),
                            List.of("wait", "pr:5", "--deadline", "1", "--result", "r.json"),
                            List.of("wait", "ticket:", "--deadline", "1", "--result", "r.json"),
                            List.of("wait", "t10000000000", "--result", "r.json"),
                            List.of("wait", "t10000000000", "--deadline", "1"));

        for (var args : wrong) {
            var answer = run(args.toArray(String[]::new));

            assertThat(answer.code()).as(args.toString()).isEqualTo(30);
            assertThat(answer.err().lines().filter(line -> line.contains("this wait call is wrong")))
                    .as(args.toString())
                    .singleElement()
                    .asString()
                    .contains("waiting again will not help", "temper wait <id>... --deadline <min> --result <file>");
        }
    }

    /// The subagent limit is help text: listed with the verbs and beside the right form of a wrong `wait` call.
    @Test
    void theSubagentWaitAdvice_isPartOfTheHelp() {
        var advice = "subagents: --deadline <= 4, re-issue on DEADLINE";

        assertThat(run().err()).contains(advice);
        assertThat(run("wait", "--help").err()).contains(advice);
    }

    /// A `wait` against a controller that answers every read with `verdict`, on a clock the sleeps advance.
    private Cli.Answer waiting(List<String> read, Option<Verdict> verdict, String subject) {
        var now = new Instant[]{Instant.parse("2026-12-05T10:00:00Z")};
        var parent = Option.some(Parent.parent(4242, now[0]));
        var env = Env.env(new Recording(calls),
                          new Reads() {
                              @Override
                              public Result<TicketReading> ticket(String ticketId) {
                                  read.add(ticketId);
                                  return Result.success(TicketReading.ticketReading(verdict, Option.none(), Option.none()));
                              }

                              @Override
                              public Result<List<String>> alarms() {
                                  return Result.success(List.of());
                              }
                          },
                          () -> now[0],
                          duration -> {
                              now[0] = now[0].plus(duration);
                              return Unit.unit();
                          },
                          () -> parent,
                          (_, _) -> Result.success(Unit.unit()),
                          (_, _) -> {
                              throw new AssertionError("a wait bundles nothing");
                          },
                          ProtocolSubmitCodec.PROTOCOL);

        return Cli.run(List.of("wait", subject, "--deadline", "1", "--result", "r.json"), Result.success(env));
    }

    @Test
    void aVerbWithNoController_refusesWithTheConfigurationsCode() {
        var answer = Cli.run(List.of("show", "t10000000000"), Refusal.auth("TEMPER_KEY is not set").<Env> result());

        assertThat(answer.code()).isEqualTo(31);
        assertThat(answer.err()).contains("TEMPER_KEY");
    }

    private record Recording(List<String> calls) implements Wire {
        @Override
        public Result<String> show(String ticketId) {
            return said("show " + ticketId);
        }

        @Override
        public Result<String> queue(Option<String> host, Option<String> state, Option<String> since) {
            return said("queue " + host.or("-") + " " + state.or("-") + " " + since.or("-"));
        }

        @Override
        public Result<String> lane(String lane) {
            return said("lane " + lane);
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
            return said("log " + ticketId);
        }

        @Override
        public Result<String> booking(String mode, String cause) {
            return said("booking " + mode + " " + cause);
        }

        @Override
        public Result<String> smallSlot(String host, String set, String cause) {
            return said("small-slot " + host + " " + set + " " + cause);
        }

        @Override
        public Result<String> memoryLimit(String host, String gib, String cause) {
            return said("memory-limit " + host + " " + gib + " " + cause);
        }

        @Override
        public Result<String> repos() {
            return said("repos");
        }

        @Override
        public Result<String> addRepo(String name, String url, String cause) {
            return said("repo-add " + name + " " + url + " " + cause);
        }

        @Override
        public Result<String> removeRepo(String name, String cause) {
            return said("repo-remove " + name + " " + cause);
        }

        @Override
        public Result<String> overbook(String host, String percent, Option<String> jobs, String cause) {
            return said("overbook " + host + " " + percent + jobs.map(count -> " " + count).or("") + " " + cause);
        }

        @Override
        public Result<String> cancel(String ticketId, String lane) {
            return said("cancel " + ticketId + " " + lane);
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
            calls.add(call);

            return Result.success(call);
        }
    }
}
