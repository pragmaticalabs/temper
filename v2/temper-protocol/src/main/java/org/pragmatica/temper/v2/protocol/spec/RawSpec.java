package org.pragmatica.temper.v2.protocol.spec;

import java.util.List;

import org.pragmatica.lang.Option;

import com.fasterxml.jackson.annotation.JsonInclude;


/// A submit as the CLI wrote it, before any check: every field is the caller's text. `Spec.parse` is the only reader.
/// `args` are Maven arguments for `build` and argv for `exec`; `tests` and `its` are the structured selection lists of
/// classes and methods (`Class` or `Class#method`); `memGiB` is `--mem`; `mutantIds` are the spec's mutants for `mutate`; `exclusive` is
/// `--exclusive`, `net` is the text of `--net` (`host` or `isolated`) and `runDeadlineSeconds` is `--deadline`, the run's bound; `bootstrap` is the module list of `--bootstrap` (#379), absent when the flag is.
public record RawSpec(String repo,
                      String sha,
                      String kind,
                      List<String> args,
                      List<String> tests,
                      List<String> its,
                      Option<Integer> memGiB,
                      int repeat,
                      boolean fresh,
                      List<String> mutantIds,
                      boolean exclusive,
                      String net,
                      Option<Integer> runDeadlineSeconds,
                      @JsonInclude(JsonInclude.Include.NON_ABSENT) Option<List<String>> bootstrap) {
    public static RawSpec rawSpec(String repo,
                                  String sha,
                                  String kind,
                                  List<String> args,
                                  List<String> tests,
                                  List<String> its,
                                  Option<Integer> memGiB,
                                  int repeat,
                                  boolean fresh,
                                  List<String> mutantIds,
                                  boolean exclusive,
                                  String net,
                                  Option<Integer> runDeadlineSeconds,
                                  Option<List<String>> bootstrap) {
        return new RawSpec(repo,
                           sha,
                           kind,
                           args,
                           tests,
                           its,
                           memGiB,
                           repeat,
                           fresh,
                           mutantIds,
                           exclusive,
                           net,
                           runDeadlineSeconds,
                           bootstrap);
    }

    /// A spec with no bootstrap: the shape every submit had before `--bootstrap` (#379).
    public static RawSpec rawSpec(String repo,
                                  String sha,
                                  String kind,
                                  List<String> args,
                                  List<String> tests,
                                  List<String> its,
                                  Option<Integer> memGiB,
                                  int repeat,
                                  boolean fresh,
                                  List<String> mutantIds,
                                  boolean exclusive,
                                  String net,
                                  Option<Integer> runDeadlineSeconds) {
        return rawSpec(repo,
                       sha,
                       kind,
                       args,
                       tests,
                       its,
                       memGiB,
                       repeat,
                       fresh,
                       mutantIds,
                       exclusive,
                       net,
                       runDeadlineSeconds,
                       Option.none());
    }
}
