package org.pragmatica.temper.v2.agent.adapter;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.pragmatica.lang.Contract;


/// A report's bytes on the way to the XML parser, with every attribute value cut to about [#KEPT] bytes (#622): the parser holds a
/// value whole, so a `<failure message="...">` of any size would otherwise be held in the heap. Only what cannot change whether the
/// report is well-formed is left out: plain text characters, whole valid references and whole valid UTF-8 characters. At the first
/// thing that could (a `<`, a control character, a bad reference or encoding) the rest passes unchanged and the parser refuses it.
/// A report in a two-byte encoding (UTF-16) passes unchanged. Marked guesses: the length kept, and that a report in a one-byte
/// encoding with characters above ASCII in a cut value is not cut further.
public final class BoundedAttributes extends FilterInputStream {
    static final int KEPT = 1<< 20;
    private static final int BUFFER = 1<< 16;
    private static final int TOKEN_LIMIT = 12;

    private enum State {
        START,
        TEXT,
        OPEN,
        BANG,
        COMMENT,
        CDATA,
        INSTRUCTION,
        TAG,
        VALUE,
        UNCHANGED
    }

    private final byte[] read = new byte[BUFFER];
    private int readAt;
    private int readEnd;
    private final byte[] ready = new byte[TOKEN_LIMIT + 2];
    private int readyAt;
    private int readyEnd;
    private final byte[] token = new byte[TOKEN_LIMIT];
    private int tokenLength;
    private State state = State.START;
    private int quote;
    private int kept;
    private boolean inReference;
    private int continuations;
    private int lastTwo;

    private BoundedAttributes(InputStream in) {
        super(in);
    }

    public static BoundedAttributes boundedAttributes(InputStream in) {
        return new BoundedAttributes(in);
    }

    /// `InputStream`'s own contract: the parser reads through it.
    @Contract
    @Override
    public int read() throws IOException {
        while (readyAt == readyEnd) {
            readyAt = 0;
            readyEnd = 0;
            if (readAt == readEnd) {
                readAt = 0;
                readEnd = Math.max(0, in.read(read));
                if (readEnd == 0 && !flush()) {
                    return -1;
                }
            } else {
                accept(read[readAt++] & 0xFF);
            }
        }

        return ready[readyAt++] & 0xFF;
    }

    @Contract
    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
        var count = 0;
        var next = 0;

        while (count < length && next >= 0) {
            next = read();
            if (next >= 0) {
                target[offset + count++] = (byte) next;
            }
        }

        return count == 0 && length > 0
               ? -1
               : count;
    }

    private boolean emit(int next) {
        ready[readyEnd++] = (byte) next;

        return true;
    }

    /// Whether anything was held back.
    private boolean flush() {
        var held = tokenLength > 0;

        for (var at = 0; at < tokenLength; at++) {
            emit(token[at]);
        }

        tokenLength = 0;

        return held;
    }

    private boolean accept(int next) {
        return switch (state) {
            case START -> started(next);
            case TEXT -> move(next,
                              next == '<'
                              ? State.OPEN
                              : State.TEXT);
            case OPEN -> opened(next);
            case BANG -> banged(next);
            case COMMENT -> closedBy(next, ('-' << 8) | '-');
            case CDATA -> closedBy(next, (']' << 8) | ']');
            case INSTRUCTION -> instruction(next);
            case TAG -> tag(next);
            case VALUE -> value(next);
            case UNCHANGED -> emit(next);
        };
    }

    private boolean move(int next, State then) {
        state = then;
        lastTwo = 0;

        return emit(next);
    }

    /// The first byte: a byte order mark of a two-byte encoding, or a zero byte, leaves the report as it is.
    private boolean started(int first) {
        return first == 0xFE || first == 0xFF || first == 0
               ? move(first, State.UNCHANGED)
               : move(first,
                      first == '<'
                      ? State.OPEN
                      : State.TEXT);
    }

    private boolean opened(int next) {
        return switch (next) {
            case '!' -> move(next, State.BANG);
            case '?' -> move(next, State.INSTRUCTION);
            case 0 -> move(next, State.UNCHANGED);
            default -> {
                state = State.TAG;
                yield tag(next);
            }
        };
    }

    private boolean banged(int next) {
        return switch (next) {
            case '-' -> move(next, State.COMMENT);
            case '[' -> move(next, State.CDATA);
            default -> move(next, State.UNCHANGED);
        };
    }

    private boolean closedBy(int next, int before) {
        if (next == '>' && lastTwo == before) {
            state = State.TEXT;
        }

        lastTwo = ((lastTwo << 8) | next) & 0xFFFF;

        return emit(next);
    }

    private boolean instruction(int next) {
        if (next == '>' && (lastTwo & 0xFF) == '?') {
            state = State.TEXT;
        }

        lastTwo = next;

        return emit(next);
    }

    private boolean tag(int next) {
        if (next == '"' || next == '\'') {
            quote = next;
            kept = 0;
            inReference = false;
            continuations = 0;

            return move(next, State.VALUE);
        }

        return move(next,
                    next == '>'
                    ? State.TEXT
                    : State.TAG);
    }

    private boolean value(int next) {
        if (tokenLength > 0) {
            return continued(next);
        }

        if (next == quote) {
            return move(next, State.TAG);
        }

        return kept < KEPT || inReference || continuations > 0
               ? keep(next)
               : cut(next);
    }

    /// A byte that stays: a reference or a character begun here is kept to its end.
    private boolean keep(int next) {
        kept++;
        inReference = next == '&' || inReference && next != ';';
        continuations = next >= 0xC0
                        ? length(next) - 1
                        : Math.max(0, continuations - 1);

        return emit(next);
    }

    private boolean cut(int next) {
        if (next == '&' || next >= 0xC2 && next <= 0xF4) {
            token[tokenLength++] = (byte) next;

            return true;
        }

        return next >= 0x20
               && next < 0x7F
               && next != '<' || next == '\t' || next == '\n' || next == '\r' || move(next, State.UNCHANGED);
    }

    private boolean continued(int next) {
        var reference = token[0] == '&';
        var fits = reference
                   ? tokenLength < TOKEN_LIMIT && (next == ';' || next == '#' || Character.isLetterOrDigit(next) && next < 0x80)
                   : next >= 0x80 && next < 0xC0;

        if (!fits) {
            flush();

            return move(next, State.UNCHANGED);
        }

        token[tokenLength++] = (byte) next;
        if (reference
            ? next != ';'
            : tokenLength < length(token[0] & 0xFF)) {
            return true;
        }

        if (reference
            ? validReference()
            : validCharacter()) {
            tokenLength = 0;

            return true;
        }

        state = State.UNCHANGED;

        return flush();
    }

    private static int length(int lead) {
        return lead >= 0xF0
               ? 4
               : lead >= 0xE0
                 ? 3
                 : 2;
    }

    /// The five predefined names, or a character reference to a character XML allows.
    private boolean validReference() {
        var name = new String(token, 1, tokenLength - 2, StandardCharsets.US_ASCII);

        return switch (name) {
            case "lt", "gt", "amp", "quot", "apos" -> true;
            default -> name.startsWith("#x")
                       ? numeric(2, 16)
                       : name.startsWith("#") && numeric(1, 10);
        };
    }

    /// The reference's digits, from `skip` characters after the `&` to before the `;`.
    private boolean numeric(int skip, int radix) {
        var point = 0;
        var digits = tokenLength - 2 - skip;

        for (var at = 1 + skip; at < tokenLength - 1 && point >= 0; at++) {
            var digit = Character.digit(token[at], radix);

            point = digit < 0 || point > 0x10FFFF
                    ? -1
                    : point * radix + digit;
        }

        return digits > 0 && legal(point);
    }

    private boolean validCharacter() {
        var lead = token[0] & 0xFF;
        var size = length(lead);
        var point = lead & (0x7F >> size);

        for (var at = 1; at < size; at++) {
            point = (point << 6) | (token[at] & 0x3F);
        }

        return point >= (size == 2
                         ? 0x80
                         : size == 3
                           ? 0x800
                           : 0x10000) && legal(point);
    }

    private static boolean legal(int point) {
        return point == 9 || point == 10 || point == 13 || point >= 0x20 && point <= 0xD7FF || point >= 0xE000 && point <= 0xFFFD || point >= 0x10000 && point <= 0x10FFFF;
    }
}
