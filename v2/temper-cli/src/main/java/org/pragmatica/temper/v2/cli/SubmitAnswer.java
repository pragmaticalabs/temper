package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.record.UsualRun;


/// What the controller answers a submit: the ticket id, whether it is the id of an existing ticket, and the line to print
/// (`ticket <id>`, or `dedup-of <id>` loud).
/// `usualRun` (temper#625) is sent only for a new ticket whose deadline is close to the usual run time.
public record SubmitAnswer(String id, boolean dedup, String text, Option<UsualRun> usualRun) {
    public static SubmitAnswer submitAnswer(String id, boolean dedup, String text) {
        return new SubmitAnswer(id, dedup, text, Option.none());
    }
}
