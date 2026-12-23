package org.pragmatica.temper.v2.cli.prove;

import java.util.List;

import org.pragmatica.lang.Option;


/// What became of one changed path: every path ends in exactly one of these.
public sealed interface Fate {
    /// The modules the path selects: its owner, or for a pom its module and every descendant by parent.
    record Selects(List<String> modules) implements Fate {
        public static Selects selects(List<String> modules) {
            return new Selects(List.copyOf(modules));
        }
    }

    /// A document: it changes no module, `reader` is selected for it, and `modules` are those whose pom names it.
    record Document(Option<String> reader, List<String> modules) implements Fate {
        public static Document document(Option<String> reader, List<String> modules) {
            return new Document(reader, List.copyOf(modules));
        }
    }

    /// The path selects every module.
    record Everything() implements Fate {
        public static Everything everything() {
            return new Everything();
        }
    }

    /// No module owns the path.
    record Other() implements Fate {
        public static Other other() {
            return new Other();
        }
    }

    /// A pom whose change is only comments, layout or the `<modules>` list; a module that such a list adds is selected on its own.
    record NoEffect() implements Fate {
        public static NoEffect noEffect() {
            return new NoEffect();
        }
    }
}
