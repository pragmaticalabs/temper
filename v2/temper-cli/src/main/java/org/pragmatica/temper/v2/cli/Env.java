package org.pragmatica.temper.v2.cli;

import java.time.InstantSource;

import org.pragmatica.temper.v2.cli.wait.ParentSource;
import org.pragmatica.temper.v2.cli.wait.Reads;
import org.pragmatica.temper.v2.cli.wait.Sleeper;


/// What the verbs run on: the controller (two views of one client), the clock, the sleeper, the parent source, the result
/// file and the source of a bundle and the JSON of a submit. The adapter builds the production one (`adapter.Wiring`); the verbs never reach outside it.
public record Env(Wire wire,
                  Reads reads,
                  InstantSource clock,
                  Sleeper sleeper,
                  ParentSource parents,
                  ResultSink results,
                  Sources sources,
                  SubmitCodec codec,
                  Progress progress,
                  ReportFiles files,
                  Builders builders) {
    public static Env env(Wire wire,
                          Reads reads,
                          InstantSource clock,
                          Sleeper sleeper,
                          ParentSource parents,
                          ResultSink results,
                          Sources sources,
                          SubmitCodec codec) {
        return new Env(wire,
                       reads,
                       clock,
                       sleeper,
                       parents,
                       results,
                       sources,
                       codec,
                       Progress.SILENT,
                       ReportFiles.NONE,
                       Builders.NONE);
    }

    public Env withProgress(Progress said) {
        return new Env(wire, reads, clock, sleeper, parents, results, sources, codec, said, files, builders);
    }

    public Env withFiles(ReportFiles writing) {
        return new Env(wire, reads, clock, sleeper, parents, results, sources, codec, progress, writing, builders);
    }

    public Env withBuilders(Builders acting) {
        return new Env(wire, reads, clock, sleeper, parents, results, sources, codec, progress, files, acting);
    }
}
