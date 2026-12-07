"""The ledger grammar, defined once (C-LEDGER-FORM, E3b). Standard library only; loaded by temper-gate and by drift-read (each from the source it has checked, never imported).

A ledger line is exactly 6 single-space fields, `<UTC> <act id> <md5 rows> <md5 terms> <rev> <sha>`, and the ledger ends with a
newline. The WHOLE ledger is read by this one total reader (C-V245-R1 F4): every line must match the one pattern, so a bad line anywhere, a blank
line or a torn last line gives no reading; the last line then governs. No counting from the right, no older form. The act id and rev are an id token (the
same alphabet as the gate's row ids; rev's alphabet is a guess: C-LEDGER-FORM names none). Reading the ledger never writes it: the
ledger is appended by root install acts.
"""
import re

ID = rb"[A-Za-z0-9][A-Za-z0-9._-]*"
MD5 = rb"([0-9a-f]{32})"
LEDGER_LINE = re.compile(rb"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z " + ID + b" " + b" ".join([MD5] * 2) + b" (" + ID + rb")" +
                         rb" [0-9a-f]{40}")


def ledger_last_line(ledger):
    """The (md5 rows, md5 terms, rev) of the ledger's last line, or None when ANY line of the ledger is malformed, the ledger is empty or does not end with
    a newline (the caller refuses): the whole ledger is parsed, not its last line."""
    if not ledger.endswith(b"\n"):
        return None
    matches = [LEDGER_LINE.fullmatch(line) for line in ledger[:-1].split(b"\n")]
    if any(m is None for m in matches):
        return None
    return tuple(matches[-1].group(i).decode("ascii") for i in (1, 2, 3))
