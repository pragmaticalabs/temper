package org.pragmatica.temper.v2.cli.prove;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.cli.Cli;
import org.pragmatica.temper.v2.cli.Env;
import org.pragmatica.temper.v2.cli.Sources;
import org.pragmatica.temper.v2.cli.Wire;
import org.pragmatica.temper.v2.cli.adapter.ProtocolSubmitCodec;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;

import static org.assertj.core.api.Assertions.assertThat;

/// Sends a planned job through everything `temper build` checks before the controller sees it.
final class BuildChecks {
    private BuildChecks() {}

    static Plan accepted(Map<String, String> poms, Plan plan) {
        plan.jobs().forEach(job -> accepted(poms, job));
        return plan;
    }

    private static void accepted(Map<String, String> poms, Plan.Job job) {
        var args = new ArrayList<>(Stream.of("build", "--src", "/src", "--repo", "o/r", "--lane", "lane-a",
                                             "--mem", String.valueOf(job.memoryGiB()),
                                             "--deadline", String.valueOf(job.limitMinutes()))
                                         .toList());
        args.addAll(job.arguments());

        var answer = Cli.run(args, Result.success(env(poms)));

        assertThat(answer.code()).as("%s: %s", job.arguments(), answer.err()).isZero();
    }

    private static Env env(Map<String, String> poms) {
        var wire = (Wire) Proxy.newProxyInstance(Wire.class.getClassLoader(),
                                                 new Class<?>[]{Wire.class},
                                                 (_, method, _) -> Result.success(method.getName().equals("upload")
                                                                                  ? "b".repeat(64)
                                                                                  : "{\"id\":\"t-1\",\"dedup\":false,\"text\":\"ticket t-1\"}"));
        var sources = new Sources() {
            @Override
            public Result<Bundle> bundle(String directory, String base) {
                return Result.success(Bundle.bundle("0123456789abcdef0123456789abcdef01234567", new byte[]{1}));
            }

            @Override
            public Result<Option<String>> missingUpstream(String directory,
                                                          String sha,
                                                          List<String> selected,
                                                          List<String> installed) {
                return Upstream.missing(poms, PomXml.pomXml(), selected, installed);
            }
        };

        return Env.env(wire, null, null, null, null, null, sources, ProtocolSubmitCodec.PROTOCOL);
    }
}
