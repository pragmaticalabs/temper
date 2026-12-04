package org.pragmatica.temper.v2.agent.source;

import org.pragmatica.lang.Option;


/// The `MAVEN_ARGS` the job runs Maven with (TK2): the build's own repository under the workspace and the read-only seed as its
/// tail, never written into a tracked config file.
public sealed interface MavenArgs {
    String DEFAULT_TAIL = "/srv/temper/m2-seed";

    static String forWorkspace(String workspace, Option<String> tail) {
        return "";
    }

    record unused() implements MavenArgs {}
}
