package org.pragmatica.temper.v2.cli;

/// What the controller answers a submit: the ticket id, whether it is the id of an existing ticket, and the line to print
/// (`ticket <id>`, or `dedup-of <id>` loud).
public record SubmitAnswer(String id, boolean dedup, String text) {
    public static SubmitAnswer submitAnswer(String id, boolean dedup, String text) {
        return new SubmitAnswer(id, dedup, text);
    }
}
