package org.pragmatica.temper.v2.cli;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.prove.ModulePaths;


/// Where the code of a submitted ticket comes from (D:1119-1121, TK2): the commit at `HEAD` of a working directory, as a git
/// bundle of `<base>..HEAD`. The adapter runs git; the verbs never do. A failure is a `Refusal` naming what git said.
public interface Sources {
    /// The bundle of `<base>..HEAD` of the repository at `directory`, with the full sha of its `HEAD`.
    Result<Bundle> bundle(String directory, String base);

    /// The bundle of `<base>..HEAD` for the repository `repo` (`owner/name`, the `--repo` the host mirrors): a source that looks at the clone's remotes counts only the remote whose URL names `repo`.
    /// A source that reads no remotes ignores `repo`; the adapter that reads the working directory overrides this.
    default Result<Bundle> bundle(String directory, String base, String repo) {
        return bundle(directory, base);
    }

    /// The text of the definitions file `spec` of the working directory `directory` (`temper mutate`): `spec` must be `.temper/mutants.json` of `directory`, the one path the driver reads from the prepared workspace
    /// (C-S6-DEFS). A source that reads no files refuses; the adapter that reads the working directory overrides this.
    default Result<String> definitions(String directory, String spec) {
        return Refusal.usage("mutate: this source reads no definitions file").result();
    }

    /// That the commit `sha` of the repository at `directory` holds the file `path` (`temper mutate`, #451): the agent reads the definitions from the checkout of the submitted sha, so a sha without the file is refused here, before the ticket exists.
    /// A source that reads no repository refuses; the adapter that reads the working directory overrides this.
    default Result<Unit> holds(String directory, String sha, String path) {
        return Refusal.usage("mutate: this source reads no repository").result();
    }

    /// The first reactor module that an entry of `selected` depends on, directly or not, and that is neither in `selected` nor in `installed`
    /// or what `installed` depends on; none when there is no such module. The poms are those of the commit `sha` of the repository at
    /// `directory`. A failure means the graph is not certain, and the caller keeps its strict rule; a source that reads no poms always fails.
    default Result<Option<String>> missingUpstream(String directory,
                                                   String sha,
                                                   List<String> selected,
                                                   List<String> installed) {
        return Refusal.usage("this source reads no poms").result();
    }

    /// The first of `paths` that names no module of the reactor under the pom `root` in the commit `sha` of the repository at
    /// `directory`; none when there is none, and for a source that reads no poms. A failure means the reactor is not known.
    default Result<Option<ModulePaths.Outside>> outsideReactor(String directory,
                                                               String sha,
                                                               String root,
                                                               List<String> paths) {
        return Result.success(Option.none());
    }

    /// `path`, when the commit `sha` of the repository at `directory` holds a regular file there (`temper script`, #550): the agent runs the file from the checkout of the submitted sha, so an absent path, a symlink, a directory or a submodule is refused here by name, before the ticket exists.
    /// A source that reads no repository refuses; the adapter that reads the working directory overrides this.
    default Result<String> script(String directory, String sha, String path) {
        return Refusal.usage("script: this source reads no repository").result();
    }

    /// The text of each of `paths` that is a file of the commit `sha` of the repository at `directory`; a source that reads no
    /// repository has none.
    default Result<Map<String, String>> texts(String directory, String sha, Set<String> paths) {
        return Result.success(Map.of());
    }

    /// The commit the bundle ends on and the bundle's bytes.
    record Bundle(String head, byte[] content) {
        public static Bundle bundle(String head, byte[] content) {
            return new Bundle(head, content);
        }
    }
}
