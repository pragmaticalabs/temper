package org.pragmatica.temper.v2.agent.manifest;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.agent.source.MavenArgs;
import org.pragmatica.temper.v2.agent.source.SeedTails;
import org.pragmatica.temper.v2.protocol.record.TicketId;
import org.pragmatica.temper.v2.protocol.spec.Arguments;
import org.pragmatica.temper.v2.protocol.spec.Arguments.Applied;
import org.pragmatica.temper.v2.protocol.spec.Arguments.MavenOption;
import org.pragmatica.temper.v2.protocol.spec.Spec;

import static org.pragmatica.lang.Option.none;
import static org.pragmatica.lang.Option.some;


/// The planner of a ticket's manifest (m1-design §2.2): from the Maven arguments of its spec (`Spec.mavenArguments`, classified once by `Arguments`) to the `ManifestSpec` the
/// manifest is computed from. `none` when the arguments reach no test phase (nothing is expected to report). The effective-POM step is `-B <help:effective-pom>
/// -Doutput=${ws}/.home/.temper/effective-pom-<ticket>.xml`, then the main step's reactor-selection options in argv order (`-pl`, `-am`, `-amd`, `-P`, `-f`, `-D`), then the
/// build's own repository (`MavenArgs.forWorkspace`, the same tokens the job runs with), so the effective POM holds exactly the reactor the main step builds. `${ws}` is
/// replaced by the workspace by `UnitArgv`, which hands the step to the unit (`job.sh`; `PomProbe` reads its product). Skip flags are not read here: the manifest rules judge them per module.
public sealed interface ManifestPlanner {
    String WORKSPACE = "${ws}";
    String OUTPUT = "-Doutput=" + WORKSPACE + "/.home/.temper/effective-pom-";

    Set<MavenOption> SELECTION = Set.of(MavenOption.PROJECTS,
                                        MavenOption.ALSO_MAKE,
                                        MavenOption.ALSO_MAKE_DEPENDENTS,
                                        MavenOption.ACTIVATE_PROFILES,
                                        MavenOption.FILE,
                                        MavenOption.DEFINE);

    static Option<ManifestSpec> plan(Spec spec, TicketId id) {
        var arguments = Arguments.arguments(spec.mavenArguments());

        return reach(arguments).map(reach -> ManifestSpec.manifestSpec(pomArgs(arguments, id, spec.repo()),
                                                                       reach,
                                                                       userProperties(arguments),
                                                                       property(arguments, "test"),
                                                                       property(arguments, "it.test")));
    }

    private static Option<Reach> reach(Arguments arguments) {
        return arguments.runsIntegrationTests()
               ? some(Reach.INTEGRATION_TEST)
               : arguments.runsTests()
                 ? some(Reach.TEST)
                 : none();
    }

    private static List<String> pomArgs(Arguments arguments, TicketId id, String repo) {
        return Stream.of(Stream.of("-B",
                                   ManifestSpec.EFFECTIVE_POM_GOAL,
                                   OUTPUT + id.value() + ".xml"),
                         arguments.options()
                                  .stream()
                                  .filter(applied -> SELECTION.contains(applied.option()))
                                  .flatMap(ManifestPlanner::rendered),
                         Arrays.stream(MavenArgs.forWorkspace(WORKSPACE,
                                                              SeedTails.forRepo(repo)).split(" ")))
                     .flatMap(part -> part)
                     .toList();
    }

    /// One selection option as its own tokens: `-pl <value>`, `-am`, `-Dname=value`.
    private static Stream<String> rendered(Applied applied) {
        var flag = applied.option().shortForm().map(form -> "-" + form).or(() -> "--" + applied.option()
                                                                                               .longForm());

        return applied.value()
                      .map(value -> applied.option() == MavenOption.DEFINE
                                    ? Stream.of(flag + value)
                                    : Stream.of(flag, value))
                      .or(() -> Stream.of(flag));
    }

    /// The `-D` properties, the last occurrence of each name (as Maven applies them); a name with no `=` is `true`, and the name is trimmed.
    private static Map<String, String> userProperties(Arguments arguments) {
        return arguments.options()
                        .stream()
                        .filter(applied -> applied.option() == MavenOption.DEFINE)
                        .flatMap(applied -> applied.value()
                                                   .stream())
                        .collect(Collectors.toMap(ManifestPlanner::name,
                                                  ManifestPlanner::value,
                                                  (_, last) -> last));
    }

    private static Option<String> property(Arguments arguments, String name) {
        return Option.option(userProperties(arguments).get(name));
    }

    private static String name(String definition) {
        var equals = definition.indexOf('=');

        return (equals < 0
                ? definition
                : definition.substring(0, equals)).trim();
    }

    private static String value(String definition) {
        var equals = definition.indexOf('=');

        return equals < 0
               ? "true"
               : definition.substring(equals + 1);
    }

    record unused() implements ManifestPlanner {}
}
