package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Path;
import java.util.List;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.ThrowingFn0;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.adapter.HostAdapters;
import org.pragmatica.temper.v2.agent.mutate.MutantDef;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;


/// The mutant definitions of a mutate unit (C-S6-DEFS): a file of the prepared workspace, read only from there. The source at the
/// submitted sha pins the file's bytes and prepare checks that the tree is that sha and clean, so no sha of the file travels. The path is
/// relative to the workspace root; one that is absolute, climbs out with `..`, or reaches a file outside through a symlink is refused, and so
/// is a file that is absent or not definitions: each is `REFUSED(preflight-undecided)` (MU2, design-v2-r2.md:566-567) and the file outside is
/// never read. Each definition read is rebuilt through `MutantDef.mutantDef`, the one way a definition is made.
public sealed interface WorkspaceMutants {
    JsonMapper MAPPER = ProtocolJson.mapper();

    static Result<List<MutantDef>> read(Path workspace, String relative) {
        return Result.lift(Causes::fromThrowable,
                           (ThrowingFn0<Path>)() -> workspace.toRealPath())
                     .flatMap(base -> within(base, relative).flatMap(target -> definitions(base, relative, target)));
    }

    /// The path is a name below the root, and there is a file at it.
    private static Result<Path> within(Path base, String relative) {
        return Result.lift(_ -> Refused.refused("not a path: " + relative),
                           () -> Path.of(relative))
                     .flatMap(path -> Verify.ensure(path,
                                                    given -> !given.isAbsolute()
                                                             && base.resolve(given)
                                                                    .normalize()
                                                                    .startsWith(base)
                                                             && !base.resolve(given)
                                                                     .normalize()
                                                                     .equals(base),
                                                    _ -> Refused.refused("the path leaves the workspace: " + relative)))
                     .map(path -> base.resolve(path)
                                      .normalize());
    }

    private static Result<List<MutantDef>> definitions(Path base, String relative, Path target) {
        return HostAdapters.presentIn(base, "/" + relative)
                           .flatMap(there -> Verify.ensure(there,
                                                           Boolean::booleanValue,
                                                           _ -> Refused.refused("absent: " + relative)))
                           .flatMap(_ -> Result.lift(_ -> Refused.refused("cannot be resolved: " + relative),
                                                     (ThrowingFn0<Path>)() -> target.toRealPath()))
                           .flatMap(real -> Verify.ensure(real,
                                                          found -> found.startsWith(base),
                                                          _ -> Refused.refused("a link leaves the workspace: " + relative)))
                           .flatMap(_ -> HostAdapters.findIn(base, "/" + relative))
                           .flatMap(found -> found.toResult(Refused.refused("absent: " + relative)))
                           .flatMap(WorkspaceMutants::document)
                           .map(WorkspaceMutants::rebuilt)
                           .mapError(WorkspaceMutants::refused);
    }

    private static Result<Document> document(String text) {
        return MAPPER.readString(text, Document.class);
    }

    private static Cause refused(Cause cause) {
        return cause instanceof Refused
               ? cause
               : Refused.refused(cause.message());
    }

    private static List<MutantDef> rebuilt(Document document) {
        return document.mutants()
                       .stream()
                       .map(def -> MutantDef.mutantDef(def.id(),
                                                       def.file(),
                                                       def.oldText(),
                                                       def.newText(),
                                                       def.expect()))
                       .toList();
    }

    /// The file's shape, in the protocol mapper's snake_case: `{"mutants": [{id, file, old_text, new_text, expect}]}`.
    record Document(List<MutantDef> mutants) {
        public Document(List<MutantDef> mutants) {
            this.mutants = List.copyOf(mutants);
            Components.nonNull(this);
        }
    }

    /// MU2: a definitions file that cannot be read from the workspace refuses the ticket before the control.
    record Refused(String reason, String message) implements Cause {
        public static Refused refused(String reason) {
            return new Refused(reason, "REFUSED(preflight-undecided): " + reason);
        }
    }

    record unused() implements WorkspaceMutants {}
}
