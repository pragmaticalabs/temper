package org.pragmatica.temper.v2.cli.adapter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.cli.MutantsFile;
import org.pragmatica.temper.v2.cli.Refusal;
import org.pragmatica.temper.v2.cli.Sources;
import org.pragmatica.temper.v2.cli.prove.ModulePaths;
import org.pragmatica.temper.v2.cli.prove.Upstream;
import org.pragmatica.temper.v2.cli.prove.adapter.GitScope;
import org.pragmatica.temper.v2.cli.prove.adapter.PomXml;
import org.pragmatica.temper.v2.protocol.spec.ScriptFile;
import org.pragmatica.temper.v2.protocol.spec.WorkspaceConfinement;


/// The bundle of a working directory's `<base>..HEAD`, made by the `git` on the path (`git bundle create - <base>..HEAD`, its ref
/// named `HEAD`). A tree with any changed or untracked path (`git status --porcelain` prints a line) is refused before the bundle is
/// made, naming the count of paths: the build would run `HEAD` while the user's disk differs, and an edit would be left out without a
/// word. The inherited `GIT_*` variables are dropped, so a hook's repository never stands in for `--src`. A git that cannot
/// be started, or that refuses (an unknown base, no repository, an empty range), is a usage refusal carrying git's own text.
/// The partner is the agent's `SourceWorkspace`, which carries what this side does not, on purpose: its git runs under a pinned
/// environment and a deadline because the bundle it reads is untrusted, while this git is the user's own, on their own repository, run
/// from their terminal (their config applies and Ctrl-C bounds it). Both sides refuse a tree that is not the committed one: this one
/// before the bundle, the agent after the checkout. A base no remote-tracking ref of the remote that names `--repo` holds is refused before the bundle too
/// (#387), naming the commit: the host's mirror cannot have it, and the run would only cost a queue cycle and a lost ticket.
/// Standard error is read after standard output: git writes only a line to it, so it never fills while output is pending.
public sealed interface GitSources {
    Sources GIT = new Working();

    /// The working directory as a source: the bundle of its `<base>..HEAD`, and the one definitions file of a mutate (C-MUTATE-WIRE), which must be `.temper/mutants.json` of the directory.
    record Working() implements Sources {
        @Override
        public Result<Sources.Bundle> bundle(String directory, String base) {
            return Refusal.usage("a working directory bundles for a repository: the check of the base needs --repo").result();
        }

        @Override
        public Result<Sources.Bundle> bundle(String directory, String base, String repo) {
            return clean(directory).flatMap(_ -> head(directory))
                        .flatMap(head -> bundled(directory, base, repo, head));
        }

        @Override
        public Result<Option<String>> missingUpstream(String directory,
                                                      String sha,
                                                      List<String> selected,
                                                      List<String> installed) {
            return GitScope.texts(directory,
                                  sha,
                                  path -> path.endsWith(".xml"))
                           .flatMap(poms -> Upstream.missing(poms,
                                                             PomXml.pomXml(),
                                                             selected,
                                                             installed));
        }

        @Override
        public Result<Option<ModulePaths.Outside>> outsideReactor(String directory,
                                                                  String sha,
                                                                  String root,
                                                                  List<String> paths) {
            return GitScope.texts(directory,
                                  sha,
                                  path -> path.endsWith(".xml"))
                           .flatMap(poms -> ModulePaths.outside(poms,
                                                                PomXml.pomXml(),
                                                                root,
                                                                paths));
        }

        @Override
        public Result<Map<String, String>> texts(String directory, String sha, Set<String> paths) {
            return GitScope.texts(directory, sha, paths::contains);
        }

        @Override
        public Result<String> definitions(String directory, String spec) {
            return fixed(directory, spec).flatMap(file -> confined(directory, file))
                        .flatMap(GitSources::readText);
        }

        @Override
        public Result<Unit> holds(String directory, String sha, String path) {
            return known(directory, sha).flatMap(_ -> present(directory, sha, path));
        }

        @Override
        public Result<String> script(String directory, String sha, String path) {
            return git(directory,
                       ScriptFile.listingCommand(sha, path).toArray(String[]::new)).flatMap(printed -> listed(sha,
                                                                                                              path,
                                                                                                              printed));
        }
    }

    /// `git cat-file -e <sha>^{commit}`: a sha the local repository does not hold cannot be asked for the file, and that is its own refusal, never a pass (#451).
    private static Result<Unit> known(String directory, String sha) {
        return git(directory, "cat-file", "-e", sha + "^{commit}").mapError(_ -> Refusal.usage("mutate: the submitted sha " + sha
                                                                                              + " is not in the local repo (" + directory
                                                                                              + "), so it cannot be asked for " + MutantsFile.FIXED))
                  .map(_ -> Unit.unit());
    }

    /// `git cat-file -e <sha>:<path>`: the file is in the commit's tree. The working file is not the answer: an ignored file passes the clean-tree check and is still not in the bundle (#451).
    private static Result<Unit> present(String directory, String sha, String path) {
        return git(directory, "cat-file", "-e", sha + ":" + path).mapError(_ -> Refusal.usage("mutate: " + path
                                                                                             + " does not exist at the submitted sha " + sha
                                                                                             + ": commit it (an ignored or untracked file is not in the bundle), the agent reads the definitions from that commit"))
                  .map(_ -> Unit.unit());
    }

    /// The commit's own entry at `path` (read by the protocol's `ScriptFile`), never the working file: an ignored file is on the disk and not in the bundle (#550).
    private static Result<String> listed(String sha, String path, byte[] printed) {
        return ScriptFile.listing(path, new String(printed, StandardCharsets.UTF_8)).mapError(cause -> Refusal.usage("script: " + cause.message()
                                                                                                                    + ": the submitted commit " + sha
                                                                                                                    + " holds no regular file there; name a committed file by its path from the root of the repository"));
    }

    private static Result<Path> fixed(String directory, String spec) {
        var expected = Path.of(directory).resolve(MutantsFile.FIXED).toAbsolutePath().normalize();

        return Path.of(spec)
                   .toAbsolutePath()
                   .normalize()
                   .equals(expected)
               ? Result.success(expected)
               : Refusal.usage("mutate: --spec must be the file " + MutantsFile.FIXED
                              + " of --src (" + expected
                              + "): the definitions travel in the source at the submitted sha, not " + spec).result();
    }

    /// The file as the agent confines it (`WorkspaceFiles`, one text `WorkspaceConfinement.OUTSIDE`): the file is not itself a link, and its real parent lies inside the real directory. A file that is not there passes, the read says so.
    /// The agent reads the checkout of the submitted sha, which carries a link as a link; this reads the working file, which is that sha's file (the clean-tree check) and so is judged the same way (#406, v421a F2).
    private static Result<Path> confined(String directory, Path file) {
        return linked(directory, file)
               ? Refusal.usage(WorkspaceConfinement.OUTSIDE.apply(MutantsFile.FIXED).message()).<Path> result()
               : Result.success(file);
    }

    /// Fail closed (design-out, not recovery): a path whose real location cannot be read is treated as outside, so the agent never sees a file submit could not vouch for.
    private static boolean linked(String directory, Path file) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Boolean>)() -> Files.isSymbolicLink(file) || Files.exists(file.getParent()) && !file.getParent()
                                                                                                                            .toRealPath()
                                                                                                                            .startsWith(Path.of(directory).toRealPath()))
                     .fold(_ -> true, linked -> linked);
    }

    private static Result<String> readText(Path file) {
        return Result.lift(failure -> Refusal.usage("mutate: cannot read " + MutantsFile.FIXED
                                                   + " (" + file
                                                   + "): " + failure.getMessage()),
                           () -> Files.readString(file));
    }

    /// What a finished git left: its exit status, its standard output as bytes and its standard error as text.
    /// A remote of the clone: its name and fetch URL.
    record Remote(String name, String url) {
        public static Remote remote(String name, String url) {
            return new Remote(name, url);
        }

        /// The URL is the repo `owner/name` at `github.com`, the one place the host's mirror is fetched from (`https://github.com/<repo>.git`): https, ssh and scp forms, with or without user info or a port, a trailing slash and `.git`, whatever the case (GitHub names do not differ by case). Another host with the same path does not count.
        public boolean names(String repo) {
            var tail = url.strip().toLowerCase(Locale.ROOT).replaceFirst("/+$", "").replaceFirst("\\.git$", "");

            return Pattern.compile("^(?:(?:https?|ssh|git)://)?(?:[^/@]*@)?github\\.com(?::\\d+)?[:/]" + Pattern.quote(repo.strip()
                                                                                                                           .toLowerCase(Locale.ROOT))
                                  + "$")
                          .matcher(tail)
                          .matches();
        }

        /// `name=url` with any user info of the URL (a token) left out.
        public String shown() {
            return name + "=" + url.replaceFirst("//[^/@]*@", "//");
        }
    }

    record Ran(int exit, byte[] output, String errors) {
        public static Ran ran(int exit, byte[] output, String errors) {
            return new Ran(exit, output, errors);
        }
    }

    private static Result<Unit> clean(String directory) {
        return git(directory, "status", "--porcelain").flatMap(GitSources::untouched);
    }

    private static Result<Unit> untouched(byte[] status) {
        return changed(new String(status, StandardCharsets.UTF_8).lines().count());
    }

    private static Result<Unit> changed(long paths) {
        return paths == 0
               ? Result.success(Unit.unit())
               : Refusal.usage(paths + (paths == 1
                                        ? " changed path"
                                        : " changed paths")
                              + " in the working tree: commit or stash them, a bundle holds HEAD only").<Unit> result();
    }

    private static Result<String> head(String directory) {
        return git(directory, "rev-parse", "HEAD").map(output -> new String(output, StandardCharsets.UTF_8).strip());
    }

    /// The prerequisites of `<base>..HEAD`, the commits `git bundle create` lists: the boundary lines (`-<sha>`) of `rev-list --boundary`.
    /// Each must be held by a remote-tracking ref (`refs/remotes/<R>/*`) of a remote R whose URL names `repo`, the one repository the
    /// host mirrors (`for-each-ref --contains` lists the refs whose history reaches it, itself included): a prerequisite only another
    /// remote (a fork) or no remote holds is one the mirror cannot have, so the prepare would fail after a queue cycle (#387). The first
    /// one that is not is refused, naming it; a clone with no remote naming `repo` is refused, naming `repo` and the remotes seen; when
    /// several remotes name it, the refs of any of them count. The check reads the local tracking refs and never fetches, so a ref that
    /// is stale (the server has moved or dropped the branch since the last fetch) still passes: that is the limit, the check refuses
    /// the commit no remote was ever seen to hold, not one the server has since lost. A shallow clone is read the same way: its boundary
    /// commit counts when a tracking ref reaches it, which is how a shallow clone of a remote branch holds its base. An empty range
    /// has no boundary and is left to `git bundle create`, which refuses it.
    private static Result<Unit> pushed(String directory, String base, String repo) {
        return git(directory, "rev-list", "--boundary", base + "..HEAD").map(GitSources::prerequisites)
                  .flatMap(shas -> shas.isEmpty()
                                   ? Result.success(Unit.unit())
                                   : mirrored(directory, repo).flatMap(remotes -> everyOneHeld(directory, shas, remotes)));
    }

    private static List<String> prerequisites(byte[] listing) {
        return new String(listing, StandardCharsets.UTF_8).lines()
                                                          .filter(line -> line.startsWith("-"))
                                                          .map(line -> line.substring(1)
                                                                           .strip())
                                                          .toList();
    }

    /// The remotes of the clone whose fetch URL names `repo` (`git remote -v` shows the URL as git will use it, rewrites applied).
    private static Result<List<Remote>> mirrored(String directory, String repo) {
        return git(directory, "remote", "-v").map(GitSources::remotes)
                  .flatMap(all -> naming(all, repo));
    }

    private static List<Remote> remotes(byte[] listing) {
        return new String(listing, StandardCharsets.UTF_8).lines()
                                                          .filter(line -> line.endsWith("(fetch)"))
                                                          .map(line -> line.substring(0,
                                                                                      line.length() - "(fetch)".length())
                                                                           .strip()
                                                                           .split("\\s+", 2))
                                                          .filter(parts -> parts.length == 2)
                                                          .map(parts -> Remote.remote(parts[0], parts[1]))
                                                          .toList();
    }

    private static Result<List<Remote>> naming(List<Remote> all, String repo) {
        var matching = all.stream().filter(remote -> remote.names(repo)).toList();

        return matching.isEmpty()
               ? Refusal.usage("no remote of this clone names --repo " + repo
                              + " (remotes seen: " + seen(all)
                              + "), so the host's mirror cannot have the base: push it to that repository, or pass --base at a commit it holds").<List<Remote>> result()
               : Result.success(matching);
    }

    private static String seen(List<Remote> all) {
        return all.isEmpty()
               ? "none"
               : String.join(", ",
                             all.stream().map(Remote::shown).toList());
    }

    private static Result<Unit> everyOneHeld(String directory, List<String> shas, List<Remote> remotes) {
        return shas.isEmpty()
               ? Result.success(Unit.unit())
               : held(directory, shas.getFirst(), remotes).flatMap(_ -> everyOneHeld(directory,
                                                                                     shas.subList(1, shas.size()),
                                                                                     remotes));
    }

    private static Result<Unit> held(String directory, String sha, List<Remote> remotes) {
        return git(directory, tracking(sha, remotes)).flatMap(refs -> refs.length > 0
                                                                      ? Result.success(Unit.unit())
                                                                      : unpushed(sha, remotes));
    }

    private static String[] tracking(String sha, List<Remote> remotes) {
        var command = new ArrayList<>(List.of("for-each-ref", "--count=1", "--format=%(refname)", "--contains", sha));

        remotes.forEach(remote -> command.add("refs/remotes/" + remote.name() + "/"));

        return command.toArray(String[]::new);
    }

    private static Result<Unit> unpushed(String sha, List<Remote> remotes) {
        return Refusal.usage("the bundle needs commit " + sha.substring(0,
                                                                        Math.min(12, sha.length()))
                            + ", which no remote-tracking branch of " + seen(remotes)
                            + " holds, so the host cannot have it: push it, or pass --base at a pushed commit").<Unit> result();
    }

    private static Result<Sources.Bundle> bundled(String directory, String base, String repo, String head) {
        return pushed(directory, base, repo).flatMap(_ -> bundle(directory, base, head));
    }

    private static Result<Sources.Bundle> bundle(String directory, String base, String head) {
        return git(directory, "bundle", "create", "--quiet", "-", base + "..HEAD").map(content -> Sources.Bundle.bundle(head,
                                                                                                                        content));
    }

    private static Result<byte[]> git(String directory, String... arguments) {
        return start(directory, arguments).flatMap(GitSources::collect)
                    .flatMap(ran -> ran.exit() == 0
                                    ? Result.success(ran.output())
                                    : Refusal.usage("git " + String.join(" ", arguments) + ": " + ran.errors().strip()).<byte[]> result());
    }

    private static Result<Process> start(String directory, String... arguments) {
        var command = new ArrayList<String>(List.of("git", "-C", directory));

        command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command);

        builder.environment().keySet().removeIf(name -> name.startsWith("GIT_"));

        return Result.lift(unstarted(), (ThrowingFn0<Process>) builder::start);
    }

    private static Result<Ran> collect(Process process) {
        return Result.all(Result.lift(unstarted(),
                                      (ThrowingFn0<byte[]>) process.getInputStream()::readAllBytes),
                          Result.lift(unstarted(),
                                      (ThrowingFn0<byte[]>) process.getErrorStream()::readAllBytes),
                          Result.lift(unstarted(),
                                      (ThrowingFn0<Integer>) process::waitFor))
                     .map((output, errors, exit) -> Ran.ran(exit,
                                                            output,
                                                            new String(errors, StandardCharsets.UTF_8)));
    }

    private static Fn1<Cause, Throwable> unstarted() {
        return thrown -> Refusal.usage("git could not run: " + Causes.fromThrowable(thrown).message());
    }

    record unused() implements GitSources {}
}
