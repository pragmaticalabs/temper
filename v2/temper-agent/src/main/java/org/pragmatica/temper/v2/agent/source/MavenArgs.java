package org.pragmatica.temper.v2.agent.source;


/// The `MAVEN_ARGS` the job runs Maven with (TK2): the build's own repository under the workspace and the read-only seed as its
/// tail, never written into a tracked config file. job.sh receives the value verbatim (`--maven-args`).
public sealed interface MavenArgs {
    static String forWorkspace(String workspace, String tail) {
        return "-Dmaven.repo.local=" + workspace + "/.m2-local -Dmaven.repo.local.tail=" + tail;
    }

    record unused() implements MavenArgs {}
}
