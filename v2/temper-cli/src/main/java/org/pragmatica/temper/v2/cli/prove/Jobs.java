package org.pragmatica.temper.v2.cli.prove;

import java.util.TreeMap;
import java.util.TreeSet;
import java.util.Set;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.pragmatica.lang.Option;


/// The job rules: which modules run alone, how the others are grouped, and the build of each. The order and the arguments depend on
/// the input's content only, never on the order it came in: runs are found again by comparing them.
///
/// Every number here is a guess taken from the prototype, not a measurement of this code.
record Jobs(PlanInput input, Reactor reactor, Map<String, List<String>> profiles, List<String> untested) {
    private static final int MAX_JOBS = 4;
    private static final double ONE_JOB_SECONDS = 900;
    private static final double LONG_MODULE_SECONDS = 600;
    private static final double SMALL_REST_SECONDS = 300;
    private static final double UNKNOWN_MODULE_SECONDS = 20;
    private static final double UNKNOWN_SHARD_SECONDS = 1500;
    private static final double BUILD_MINUTES = 8;
    private static final int LIMIT_FACTOR = 2;
    private static final int MIN_LIMIT_MINUTES = 30;
    private static final int MAX_LIMIT_MINUTES = 240;
    private static final int DEFAULT_MEMORY_GIB = 4;
    private static final int MANY_MODULES = 40;

    private static Jobs jobs(PlanInput input, Reactor reactor, List<String> untested) {
        return new Jobs(input, reactor, reactor.profiles(), untested);
    }

    static List<Plan.Job> jobs(PlanInput input,
                               Reactor reactor,
                               SortedSet<String> tested,
                               List<String> untested,
                               SortedMap<String, List<List<String>>> shards,
                               List<String> compiled) {
        var planner = jobs(input, reactor, untested);

        return Stream.concat(planner.all(tested, shards).stream(),
                             planner.compileJobs(compiled))
                     .toList();
    }

    /// What each job's verdict compares. A module without tests, or one that is only compiled, has no counted class.
    static List<Plan.Required> required(PlanInput input,
                                        List<Plan.Job> jobs,
                                        List<String> untested,
                                        List<String> compiled) {
        var notTested = Stream.concat(untested.stream(), compiled.stream()).collect(Collectors.toSet());

        return jobs.stream()
                   .map(job -> required(input, job, notTested))
                   .toList();
    }

    private static Plan.Required required(PlanInput input, Plan.Job job, Set<String> notTested) {
        var listed = job.shard().flatMap(shard -> shardList(input, job.modules(), shard));
        var counted = job.modules()
                         .stream()
                         .filter(module -> !notTested.contains(module))
                         .flatMap(module -> Option.option(input.testNames().get(module))
                                                  .stream()
                                                  .map(names -> Map.entry(module,
                                                                          own(names, listed))))
                         .filter(entry -> !entry.getValue()
                                                .isEmpty())
                         .collect(Collectors.toMap(Map.Entry::getKey,
                                                   Map.Entry::getValue,
                                                   (first, _) -> first,
                                                   TreeMap::new));
        var unread = job.modules()
                        .stream()
                        .filter(input.unread()::containsKey)
                        .collect(Collectors.toCollection(TreeSet::new));

        return Plan.Required.required(job, counted, unread, namesakes(input, counted));
    }

    /// The counted names that stand in more than one module, with those modules. Every module of the repository is looked at,
    /// selected or not: what runs in a job is not known from the selection alone.
    private static SortedMap<String, SortedSet<String>> namesakes(PlanInput input,
                                                                  SortedMap<String, List<String>> counted) {
        var names = counted.values().stream().flatMap(List::stream).collect(Collectors.toSet());
        var standing = input.standing()
                            .entrySet()
                            .stream()
                            .flatMap(module -> module.getValue()
                                                     .stream()
                                                     .filter(names::contains)
                                                     .map(name -> Map.entry(name,
                                                                            module.getKey())))
                            .collect(Collectors.groupingBy(Map.Entry::getKey,
                                                           TreeMap::new,
                                                           Collectors.mapping(Map.Entry::getValue,
                                                                              Collectors.toCollection(TreeSet::new))));
        var shared = new TreeMap<String, SortedSet<String>>(standing);

        shared.values().removeIf(modules -> modules.size() < 2);

        return shared;
    }

    private static Option<List<String>> shardList(PlanInput input, List<String> modules, int shard) {
        return Option.from(modules.stream()
                                  .flatMap(module -> Option.option(input.shardLists().get(module)).stream())
                                  .flatMap(lists -> lists.stream()
                                                         .skip(shard - 1L)
                                                         .limit(1))
                                  .findFirst());
    }

    /// The names a job runs: all of them, or those whose simple name its shard lists.
    private static List<String> own(List<String> names, Option<List<String>> listed) {
        return names.stream()
                    .filter(name -> listed.map(list -> list.contains(name.substring(name.lastIndexOf('.') + 1)))
                                          .or(true))
                    .sorted()
                    .toList();
    }

    /// The modules `prove.json` leaves to CI are compiled, their tests not run: those of the default build together, a profile
    /// module alone. Their upstream is installed, never they themselves.
    private Stream<Plan.Job> compileJobs(List<String> compiled) {
        var plain = compiled.stream().filter(module -> profilesOf(module).isEmpty()).toList();
        var together = plain.isEmpty()
                       ? Stream.<List<String>> empty()
                       : Stream.of(plain);
        var alone = compiled.stream().filter(module -> !profilesOf(module).isEmpty()).map(List::of);

        return Stream.concat(together, alone).map(modules -> compileJob(modules));
    }

    private Plan.Job compileJob(List<String> modules) {
        var active = modules.stream().flatMap(module -> profilesOf(module).stream()).distinct().sorted().toList();
        var closure = reactor.closure(modules);
        var needed = closure.stream()
                            .filter(module -> !module.isEmpty()
                                              && !modules.contains(module)
                                              && profilesOf(module).isEmpty());
        var first = input.file().buildFirst().stream().filter(reactor.modules()::containsKey);
        var bootstrap = Stream.concat(first, needed).map(Jobs::named).distinct().sorted().toList();
        var selected = active.isEmpty()
                       ? selectedByList(modules)
                       : builtAlone(modules.getFirst());
        var words = Stream.of(option("--bootstrap", bootstrap),
                              Stream.of("--"),
                              selected,
                              active.stream().map(profile -> "-P" + profile),
                              Stream.of("test-compile"),
                              input.file().arguments().stream())
                          .flatMap(found -> found)
                          .toList();

        return Plan.Job.job(modules, Option.none(), memory(modules, Option.none(), closure), MIN_LIMIT_MINUTES, words);
    }

    private List<Plan.Job> all(SortedSet<String> tested, SortedMap<String, List<List<String>>> shards) {
        var whole = tested.stream().filter(module -> !shards.containsKey(module)).toList();
        var own = whole.stream()
                       .filter(module -> input.file()
                                              .rule(module)
                                              .map(ProveFile.ModuleRule::ownJob)
                                              .or(false))
                       .toList();
        var alone = whole.stream().filter(module -> !own.contains(module) && !profilesOf(module).isEmpty()).toList();
        // a module without tests is grouped like any other, whatever `prove.json` says about how its tests run
        var plain = Stream.concat(whole.stream().filter(module -> !own.contains(module) && !alone.contains(module)),
                                  untested.stream().filter(module -> profilesOf(module).isEmpty()))
                          .sorted()
                          .toList();
        var profiled = Stream.concat(alone.stream(),
                                     untested.stream().filter(module -> !profilesOf(module).isEmpty()))
                             .sorted();
        var groups = Stream.concat(separated(grouped(plain,
                                                     Math.max(1, MAX_JOBS - own.size()))).stream(),
                                   Stream.concat(profiled, own.stream()).map(List::of));
        var together = groups.map(modules -> job(modules, Option.none(), List.of(), seconds(modules)));
        var split = shards.entrySet().stream().flatMap(entry -> shardJobs(entry.getKey(), entry.getValue()));

        return Stream.concat(together, split).toList();
    }

    private Stream<Plan.Job> shardJobs(String module, List<List<String>> lists) {
        return IntStream.range(0,
                               lists.size())
                        .mapToObj(index -> job(List.of(module),
                                               Option.some(index + 1),
                                               lists.get(index),
                                               shardSeconds(module,
                                                            lists.get(index),
                                                            lists.size())));
    }

    /// What the jobs build: what each names depends on, the whole reactor for one that installs everything, and `buildFirst`.
    static List<String> built(PlanInput input, Reactor reactor, List<Plan.Job> jobs) {
        var everything = jobs.stream()
                             .anyMatch(job -> job.modules()
                                                 .stream()
                                                 .anyMatch(module -> input.file()
                                                                          .rule(module)
                                                                          .map(ProveFile.ModuleRule::installsEverything)
                                                                          .or(false)));
        var roots = Stream.concat(jobs.stream().flatMap(job -> job.modules()
                                                                  .stream()),
                                  input.file().buildFirst().stream().filter(reactor.modules()::containsKey))
                          .toList();

        return (everything
                ? reactor.modules()
                         .keySet()
                : reactor.closure(roots)).stream()
                                         .sorted()
                                         .toList();
    }

    /// The `seconds` of the module in prove.json, else its own timing.
    private Option<Double> measured(String module) {
        return input.file()
                    .rule(module)
                    .flatMap(ProveFile.ModuleRule::seconds)
                    .map(Integer::doubleValue)
                    .orElse(() -> Option.option(input.seconds().get(module)));
    }

    /// The measured time of the module, else what its timed classes take together.
    private double weight(String module) {
        return untested.contains(module)
               ? UNKNOWN_MODULE_SECONDS
               : measured(module).or(() -> timedClasses(module));
    }

    private double timedClasses(String module) {
        var timed = Selection.classesOf(input, module)
                             .stream()
                             .filter(input.seconds()::containsKey)
                             .mapToDouble(input.seconds()::get)
                             .summaryStatistics();

        return timed.getCount() == 0
               ? UNKNOWN_MODULE_SECONDS
               : timed.getSum();
    }

    private double seconds(Collection<String> modules) {
        return modules.stream()
                      .mapToDouble(this::weight)
                      .sum();
    }

    private double shardSeconds(String module, List<String> classes, int shards) {
        return percentile(module).map(untimed -> sum(classes, untimed))
                         .or(() -> measured(module).map(total -> total / shards)
                                           .or(UNKNOWN_SHARD_SECONDS));
    }

    private double sum(List<String> classes, double untimed) {
        return classes.stream()
                      .mapToDouble(name -> input.seconds()
                                                .getOrDefault(name, untimed))
                      .sum();
    }

    /// What a class without a timing weighs in a shard: the 75th percentile of the module's timed classes, interpolated between
    /// the two nearest and rounded up. None when no class of the module is timed.
    private Option<Double> percentile(String module) {
        var timed = Selection.classesOf(input, module)
                             .stream()
                             .filter(input.seconds()::containsKey)
                             .mapToDouble(input.seconds()::get)
                             .sorted()
                             .toArray();

        return Option.some(timed)
                     .filter(values -> values.length > 0)
                     .map(Jobs::upperQuartile);
    }

    private static double upperQuartile(double[] sorted) {
        var position = (sorted.length - 1) * 0.75;
        var lower = (int) position;
        var upper = Math.min(lower + 1, sorted.length - 1);

        return Math.ceil(sorted[lower] + (sorted[upper] - sorted[lower]) * (position - lower));
    }

    /// One group when the modules are short together; else each long one alone and the rest spread over the groups that are left.
    private List<List<String>> grouped(List<String> modules, int room) {
        if (seconds(modules) <= ONE_JOB_SECONDS) {
            return modules.isEmpty()
                   ? List.of()
                   : List.of(modules);
        }

        var longest = longestFirst();
        var heavy = modules.stream()
                           .filter(module -> weight(module) >= LONG_MODULE_SECONDS)
                           .sorted(longest)
                           .limit(room - 1)
                           .toList();
        var rest = modules.stream().filter(module -> !heavy.contains(module)).sorted(longest).toList();
        var groups = heavy.stream().map(List::of).collect(Collectors.toCollection(ArrayList<List<String>>::new));

        if (!heavy.isEmpty() && seconds(rest) <= SMALL_REST_SECONDS) {
            // a job of its own would cost more in building what comes first than the tests it runs
            groups.set(groups.size() - 1,
                       Stream.concat(groups.getLast().stream(),
                                     rest.stream()).sorted().toList());

            return groups;
        }

        spread(rest,
               seconds(rest) <= ONE_JOB_SECONDS
               ? 1
               : Math.max(1,
                          room - heavy.size())).stream()
              .filter(group -> !group.isEmpty())
              .map(group -> group.stream()
                                 .sorted()
                                 .toList())
              .forEach(groups::add);

        return groups;
    }

    /// Each module, longest first, into the group with the least so far.
    private List<List<String>> spread(List<String> modules, int count) {
        var groups = Stream.generate(() -> (List<String>) new ArrayList<String>()).limit(count).toList();

        modules.forEach(module -> groups.stream()
                                        .min(Comparator.comparingDouble(this::seconds))
                                        .ifPresent(group -> group.add(module)));

        return groups;
    }

    /// Two modules that count one class name never share a job, nor does one that counts it and one that only holds it: a report
    /// names a class without its module, so either would stand for the other. A module that has to leave its group goes, longest
    /// first, into the least loaded group that takes it, else into a new one, also above the usual number of jobs. Groups without
    /// such a pair stay as they are.
    private List<List<String>> separated(List<List<String>> groups) {
        var kept = groups.stream().map(this::apart).toList();
        var staying = kept.stream().flatMap(List::stream).collect(Collectors.toSet());

        return groups.stream()
                     .flatMap(List::stream)
                     .filter(module -> !staying.contains(module))
                     .sorted(longestFirst())
                     .reduce(kept,
                             this::placed,
                             (first, _) -> first);
    }

    private List<String> apart(List<String> group) {
        var taken = group.stream()
                         .sorted(longestFirst())
                         .reduce(List.<String> of(),
                                 this::admitted,
                                 (first, _) -> first);

        return group.stream()
                    .filter(taken::contains)
                    .toList();
    }

    private List<String> admitted(List<String> taken, String module) {
        return takes(taken, module)
               ? Stream.concat(taken.stream(),
                               Stream.of(module))
                       .toList()
               : taken;
    }

    private List<List<String>> placed(List<List<String>> groups, String module) {
        var into = Option.from(IntStream.range(0,
                                               groups.size())
                                        .boxed()
                                        .filter(index -> takes(groups.get(index),
                                                               module))
                                        .min(Comparator.comparingDouble(index -> seconds(groups.get(index)))));

        return into.map(index -> joined(groups, index, module))
                   .or(() -> Stream.concat(groups.stream(),
                                           Stream.of(List.of(module)))
                                   .toList());
    }

    private static List<List<String>> joined(List<List<String>> groups, int into, String module) {
        return IntStream.range(0,
                               groups.size())
                        .mapToObj(index -> index == into
                                           ? Stream.concat(groups.get(index).stream(),
                                                           Stream.of(module))
                                                   .sorted()
                                                   .toList()
                                           : groups.get(index))
                        .toList();
    }

    private boolean takes(List<String> group, String module) {
        return group.stream()
                    .noneMatch(other -> counts(module, other) || counts(other, module));
    }

    /// Whether a class name that `counting` counts stands in `holding`.
    private boolean counts(String counting, String holding) {
        var held = new HashSet<>(input.standing().getOrDefault(holding, List.of()));

        return input.testNames()
                    .getOrDefault(counting,
                                  List.of())
                    .stream()
                    .anyMatch(held::contains);
    }

    private Comparator<String> longestFirst() {
        return Comparator.comparingDouble(this::weight).reversed();
    }

    private List<String> profilesOf(String module) {
        return profiles.getOrDefault(module, List.of());
    }

    private Plan.Job job(List<String> modules, Option<Integer> shard, List<String> tests, double seconds) {
        var single = modules.size() == 1 && !untested.contains(modules.getFirst())
                     ? input.file().rule(modules.getFirst())
                     : Option.<ProveFile.ModuleRule> none();
        var active = modules.stream().flatMap(module -> profilesOf(module).stream()).distinct().sorted().toList();
        var everything = single.map(ProveFile.ModuleRule::installsEverything).or(false);
        var closure = everything
                      ? reactor.modules().keySet()
                      : reactor.closure(modules);
        var limit = LIMIT_FACTOR * (BUILD_MINUTES + seconds / 60);

        return Plan.Job.job(modules,
                            shard,
                            memory(modules, single, closure),
                            (int) Math.min(MAX_LIMIT_MINUTES, Math.max(MIN_LIMIT_MINUTES, limit)),
                            arguments(modules, single, tests, active, everything, closure));
    }

    private int memory(List<String> modules, Option<ProveFile.ModuleRule> single, Collection<String> closure) {
        var sizes = input.file().memory();
        var standard = sizes.standard().or(DEFAULT_MEMORY_GIB);
        var several = sizes.severalModules().or(standard);

        if (modules.size() > MANY_MODULES) {
            return sizes.manyModules()
                        .or(several);
        }

        var base = modules.size() > 1
                   ? several
                   : standard;
        var used = sizes.using()
                        .entrySet()
                        .stream()
                        .filter(entry -> closure.contains(entry.getKey()))
                        .map(Map.Entry::getValue);
        var own = modules.stream()
                         .flatMap(module -> input.file()
                                                 .rule(module)
                                                 .flatMap(ProveFile.ModuleRule::memoryGiB)
                                                 .stream());

        return single.flatMap(ProveFile.ModuleRule::memoryGiB)
                     .or(() -> Stream.of(Stream.of(base),
                                         used,
                                         own)
                                     .flatMap(sized -> sized)
                                     .reduce(base, Math::max));
    }

    private List<String> arguments(List<String> modules,
                                   Option<ProveFile.ModuleRule> single,
                                   List<String> tests,
                                   List<String> active,
                                   boolean everything,
                                   Collection<String> closure) {
        var first = modules.getFirst();
        var skipping = single.isEmpty()
                       ? Stream.<String> empty()
                       : Arguments.skipping(reactor, input.file(), first).or(List.of()).stream();
        var selected = active.isEmpty()
                       ? selectedByList(modules)
                       : builtAlone(first);
        var goal = single.flatMap(ProveFile.ModuleRule::goal).or("verify");
        var passed = single.flatMap(ProveFile.ModuleRule::arguments).or(input.file().arguments());

        return Stream.of(option("--bootstrap",
                                bootstrap(modules, active, everything, closure)),
                         option("--tests", tests),
                         Stream.of("--"),
                         selected,
                         active.stream().map(profile -> "-P" + profile),
                         Stream.of(goal),
                         passed.stream(),
                         skipping)
                     .flatMap(words -> words)
                     .toList();
    }

    /// A profile module is built from its own pom. Where that pom lists modules, `-N` keeps their tests out of the job.
    private Stream<String> builtAlone(String module) {
        var pom = reactor.modules().get(module);

        return pom.aggregates()
               ? Stream.of("-f", pom.file(), "-N")
               : Stream.of("-f", pom.file());
    }

    private static Stream<String> option(String name, List<String> values) {
        return values.isEmpty()
               ? Stream.empty()
               : Stream.of(name, String.join(",", values));
    }

    private static Stream<String> selectedByList(List<String> modules) {
        var list = Stream.of("-pl",
                             modules.stream().map(Jobs::named).collect(Collectors.joining(",")));

        return modules.size() > 1
               ? Stream.concat(list, Stream.of("-fae"))
               : list;
    }

    /// What `temper build` installs without tests before the run: a profile module cannot be named there, so its job names what it
    /// depends on.
    private List<String> bootstrap(List<String> modules,
                                   List<String> active,
                                   boolean everything,
                                   Collection<String> closure) {
        var needed = everything || !active.isEmpty()
                     ? closure.stream().filter(module -> !module.isEmpty() && profilesOf(module).isEmpty())
                     : installed(modules);
        var first = input.file().buildFirst().stream().filter(reactor.modules()::containsKey);

        return Stream.concat(first, needed)
                     .map(Jobs::named)
                     .distinct()
                     .sorted()
                     .toList();
    }

    /// The modules with tests, and what those without depend on. A module without tests is left out: a break in it would stop the
    /// job in the install step, before any test ran.
    private Stream<String> installed(List<String> modules) {
        var apart = modules.stream().filter(untested::contains).toList();
        var below = reactor.closure(apart)
                           .stream()
                           .filter(module -> !module.isEmpty()
                                             && !apart.contains(module)
                                             && profilesOf(module).isEmpty());

        return Stream.concat(modules.stream().filter(module -> !apart.contains(module)),
                             below);
    }

    private static String named(String module) {
        return module.isEmpty()
               ? "."
               : module;
    }
}
