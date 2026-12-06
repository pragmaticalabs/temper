package org.pragmatica.temper.v2.arch;

import java.util.function.Supplier;
import java.util.stream.Stream;

/// The control of `AgentWiring`: a root that reaches one entry by a plain call, one by a lambda, one by a method reference, one by a seam
/// implementation that is instantiated, and leaves four unreached (an orphan, what only the orphan reaches, a seam implementation that is
/// never instantiated: its constructor and its method). The detector must name exactly those four, or a green rule over the real classes
/// proves nothing.
public final class WiringFixture {
    private WiringFixture() {}

    public interface Root {
        static int main() {
            Supplier<Integer> viaLambda = () -> ViaLambda.viaLambda();

            return Called.called() + viaLambda.get() + Stream.of(1).map(ViaReference::viaReference).findFirst().orElse(0) + new Live().answer()
                   + Seam.use(new Live());
        }
    }

    public interface Called {
        static int called() {
            return 1;
        }
    }

    public interface ViaLambda {
        static int viaLambda() {
            return 2;
        }
    }

    public interface ViaReference {
        static int viaReference(int value) {
            return value;
        }
    }

    public interface Seam {
        int answer();

        static int use(Seam seam) {
            return seam.answer();
        }
    }

    public record Live() implements Seam {
        @Override
        public int answer() {
            return 3;
        }
    }

    public record Dead() implements Seam {
        @Override
        public int answer() {
            return 4;
        }
    }

    public interface Orphan {
        static int orphan() {
            return OnlyTheOrphanReaches.reached();
        }
    }

    public interface OnlyTheOrphanReaches {
        static int reached() {
            return 5;
        }
    }
}
