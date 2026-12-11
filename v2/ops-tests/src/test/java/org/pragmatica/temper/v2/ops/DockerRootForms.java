package org.pragmatica.temper.v2.ops;

import java.util.List;

/// The ONE input list for the data-root form, which root-io (`mkdir --owner`, OWNED_DIR_FORM) and seed-host (DOCKER_ROOT_FORM) each spell on their own, because the
/// two stdlib scripts never import each other. RootIoOwnerTest and SeedHostDockerRootTest both run every input and assert the answer in this table, so the two
/// spellings accept and refuse the SAME inputs: a drift in either regex turns one of them red.
public final class DockerRootForms {
    private DockerRootForms() {}

    public record Form(String input, boolean accepted) {
        @Override
        public String toString() {
            return (accepted ? "accept " : "refuse ") + input.replace("\n", "\\n");
        }
    }

    public static List<Form> all() {
        return List.of(accept("/var/lib/temper-docker"),
                       accept("/var/lib/a"),
                       accept("/var/lib/0"),
                       accept("/var/lib/a.b-c"),
                       accept("/var/lib/a.."),
                       accept("/var/lib/a."),
                       refuse("/var/lib"),
                       refuse("/var/lib/"),
                       refuse("/var/lib/a/b"),
                       refuse("/var/lib/../etc"),
                       refuse("/var/lib/.."),
                       refuse("/var/lib/."),
                       refuse("/var/lib/./a"),
                       refuse("/var/lib/a/."),
                       refuse("/var/lib/a/"),
                       refuse("/var/lib//a"),
                       refuse("//var/lib/a"),
                       refuse("/etc/x"),
                       refuse("/etc/sudoers.d/evil"),
                       refuse("/etc/systemd/system/x.d"),
                       refuse("/var/libx/a"),
                       refuse("var/lib/a"),
                       refuse("/var/lib/a b"),
                       refuse("/var/lib/a%h"),
                       refuse("/var/lib/%h"),
                       refuse("/var/lib/.hidden"),
                       refuse("/var/lib/-x"),
                       refuse("/var/lib/A"),
                       refuse("/var/lib/a_b"),
                       refuse("/var/lib/é"),
                       refuse("/var/lib/a\n"),
                       refuse("/var/lib/a\tb"),
                       refuse(""));
    }

    private static Form accept(String input) {
        return new Form(input, true);
    }

    private static Form refuse(String input) {
        return new Form(input, false);
    }
}
