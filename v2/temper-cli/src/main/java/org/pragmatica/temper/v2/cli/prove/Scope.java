package org.pragmatica.temper.v2.cli.prove;

import java.util.List;
import java.util.Map;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The scope of a change. Stub.
public record Scope(List<String> changed,
                    List<String> dependents,
                    Option<String> everything,
                    List<String> otherFiles,
                    Map<String, Fate> fates) {
    public static Result<Scope> scope(ScopeInput input) {
        return Result.success(new Scope(List.of(), List.of(), Option.none(), List.of(), Map.of()));
    }
}
