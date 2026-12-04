package org.pragmatica.temper.v2.cli.github;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;


/// One check run of a commit; `conclusion` and `completedAt` are empty until it completed.
public record CheckRun(String name,
                       String status,
                       Option<String> conclusion,
                       Option<UtcInstant> startedAt,
                       Option<UtcInstant> completedAt) {
    public static CheckRun checkRun(String name,
                                    String status,
                                    Option<String> conclusion,
                                    Option<UtcInstant> startedAt,
                                    Option<UtcInstant> completedAt) {
        return new CheckRun(name, status, conclusion, startedAt, completedAt);
    }
}
