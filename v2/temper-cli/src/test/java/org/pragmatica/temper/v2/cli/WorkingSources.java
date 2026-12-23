package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.temper.v2.cli.adapter.GitSources;

/// A test source: the bundle is the one given, and the definitions file of a `mutate` is read by the production reader (`GitSources.GIT`), the adapter that reads the working directory.
final class WorkingSources {
    private WorkingSources() {}

    static Sources bundling(Sources.Bundle bundle) {
        return new Sources() {
            @Override
            public Result<Bundle> bundle(String directory, String base) {
                return Result.success(bundle);
            }

            @Override
            public Result<String> definitions(String directory, String spec) {
                return GitSources.GIT.definitions(directory, spec);
            }

            @Override
            public Result<Unit> holds(String directory, String sha, String path) {
                return GitSources.GIT.holds(directory, sha, path);
            }

            @Override
            public Result<String> script(String directory, String sha, String path) {
                return GitSources.GIT.script(directory, sha, path);
            }
        };
    }
}
