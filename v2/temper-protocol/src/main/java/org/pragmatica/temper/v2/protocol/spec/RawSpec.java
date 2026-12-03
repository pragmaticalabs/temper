package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;

import org.pragmatica.lang.Option;


/// A submit as the CLI wrote it, before any check: every field is the caller's text. `Spec.parse` is the only reader.
/// `args` are Maven arguments for `build` and argv for `exec`; `tests` and `its` are the structured selection lists of
/// classes and methods (`Class` or `Class#method`); `memGiB` is `--mem`; `mutantIds` are the spec's mutants for `mutate`.
public record RawSpec(String repo,
                      String sha,
                      String kind,
                      List<String> args,
                      List<String> tests,
                      List<String> its,
                      Option<Integer> memGiB,
                      int repeat,
                      boolean fresh,
                      List<String> mutantIds) {
    public static RawSpec rawSpec(String repo,
                                  String sha,
                                  String kind,
                                  List<String> args,
                                  List<String> tests,
                                  List<String> its,
                                  Option<Integer> memGiB,
                                  int repeat,
                                  boolean fresh,
                                  List<String> mutantIds) {
        return new RawSpec(repo, sha, kind, args, tests, its, memGiB, repeat, fresh, mutantIds);
    }
}
