package org.pragmatica.temper.v2.cli.prove;

import java.util.List;

import org.pragmatica.lang.Option;


/// The plan of one commit with what the verdict is bound to (temper#553). `baseMoved` are the modules the jobs build that the base
/// changed since `branchPoint`: a warning when the plan is printed, the refusal when jobs are sent. `missingTimings` are the timing
/// files `prove.json` names and the branch point lacks; `repository` is the `owner/name` of the `origin` remote, when it is one.
public record Proving(String commit,
                      String branchPoint,
                      Scope scope,
                      Plan plan,
                      List<String> missingTimings,
                      List<String> baseMoved,
                      Option<String> repository) {
    public static Proving proving(String commit,
                                  String branchPoint,
                                  Scope scope,
                                  Plan plan,
                                  List<String> missingTimings,
                                  List<String> baseMoved,
                                  Option<String> repository) {
        return new Proving(commit,
                           branchPoint,
                           scope,
                           plan,
                           List.copyOf(missingTimings),
                           List.copyOf(baseMoved),
                           repository);
    }
}
