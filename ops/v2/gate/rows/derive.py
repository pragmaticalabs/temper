#!/usr/bin/env python3
"""derive.py <frozen-dir> <out-dir> | derive.py --ids

The gate's data files under the big-bang plan (bigbang-plan.md §1 "rows/host-gates.rows, v1 rows", §2 G3; C-BB-PLAN §5.3) as C-V2-TIERS
§13.4 narrows them (delta r2.2, E3/E4; C-V224-GUESSES): the frozen r13j rows (frozen-r13j/, byte copies) minus the ten dropped row ids, and
the entry points without the per-host first-act staging and without the `map:` lines. `host-steps.rows` and `hosts.map` are dropped: no
file is derived for them.
Nothing here is a hand edit: the output files are exactly this script's output, and RowsPinTest runs it and compares.

  host-gates.rows  : every block whose `id:` is dropped (DROPPED, DROPPED_ROWS) removed (block + its blank-line separator), then PATH applied
  entry-points.rows: the three `first-act:` lines and the three `map:` lines (each run with the blank line after it) removed, the header
                     comment restated, ` from <stage>` removed from every `hosts:` part (E4), and the temperd row's three lines (C-STK-R1 3)

stdlib only; a drop or substitution that finds nothing (or twice) is an error, so the table cannot go stale unnoticed.
"""
import os
import re
import sys

DROPPED = ["sockwatch-stop", "aether-terminate", "v1-closed-read", "controller-hosts-read", "v1-controller-restart",
           "kiln-stop", "temper-pg-recreate", "s3a-rollback", "temperd-stop", "unseed",
           "controller-deploy"]  # the last: C-134N item 6, a root owner act (no production code issues it as uid temper)

# C-V2-LAYOUT-B: `seed-host` is a root provisioning act run by the provisioner, never by uid temper through the gate (its apply writes the ledger,
# C-BB2-LEDGER-PATH 1): its ROW is dropped. The word stays where other rows name the script, so this list is row ids only, not a whole-token ban.
DROPPED_ROWS = ["seed-host"]

# C-V2-LAYOUT-A: the installed layout mirrors ops/v2 under ONE prefix, so a surviving gate act's script path moves from the superseded
# /usr/local/lib/temper-v2/gate/lib/ (alloc x2, drift-read: 3 acts); `alloc` is ops/v2/gate/lib/alloc (C-V2-LAYOUT-C), drift-read lives there
# too. frozen-r13j/ is never edited, so the move is applied here, exactly PATH_ACTS times.
PATH = ("/usr/local/lib/temper-gate/", "/usr/local/lib/temper-v2/gate/lib/")
PATH_ACTS = 3

# C-V2-LAYOUT-B (CTO, C7): the two C7 acts run the narrow root program provision/oomd-dropins (the drop-ins and `systemd-oomd` only: no ledger,
# no gate input) with the verb pinned in the template, not `seed-host c7-on|c7-off` (the provisioner's script, never in a live row).
# (exact frozen act line, replacement); each occurs exactly once.
ACTS = [("act: gate /usr/local/sbin/seed-host c7-on | target: the drop-ins and `systemd-oomd` (fixed by `seed-host`)",
         "act: gate /usr/local/lib/temper-v2/provision/oomd-dropins on | target: the drop-ins and `systemd-oomd` (fixed by `oomd-dropins`)"),
        ("act: gate /usr/local/sbin/seed-host c7-off | target: the same",
         "act: gate /usr/local/lib/temper-v2/provision/oomd-dropins off | target: the same")]


def read(path):
    with open(path, "rb") as f:
        return f.read().decode("utf-8")


def block_id(chunk):
    for line in chunk.split("\n"):
        if line and not line.startswith("#"):
            return line[4:] if line.startswith("id: ") else None
    return None


def host_gates(text):
    chunks = text.split("\n\n")
    seen = []
    keep = []
    for chunk in chunks:
        bid = block_id(chunk)
        if bid in DROPPED or bid in DROPPED_ROWS:
            seen.append(bid)
        else:
            keep.append(chunk)
    missing = [i for i in DROPPED + DROPPED_ROWS if seen.count(i) != 1]
    if missing:
        sys.exit("derive: dropped ids not found exactly once as a block: %s" % missing)
    if chunks[-1] is not keep[-1]:
        sys.exit("derive: the last block is dropped; the file's final newline would move")
    out = "\n\n".join(keep)
    if out.count(PATH[0]) != PATH_ACTS:
        sys.exit("derive: %r occurs %d times, want %d" % (PATH[0], out.count(PATH[0]), PATH_ACTS))
    for old, new in ACTS:
        if out.count(old) != 1:
            sys.exit("derive: act %r occurs %d times, want 1" % (old, out.count(old)))
        out = out.replace(old, new)
    return out.replace(*PATH)


ENTRY_HEAD_END = "# Entry point blocks"
ENTRY_HEAD = """# entry-points.rows: uid `temper`'s entry points per host
# (design-v2-r13 §13.4.7; C-E1, C-R2), as C-V2-TIERS §13.4 narrows it (E4): no first-act lines and no `from <stage>` on a `hosts:` part;
# a host's install act precedes every v2 act on it, and the gate's ledger read refuses otherwise. `hosts.map` is dropped (E3), and
# with it the `map:` lines (C-V224-GUESSES): nothing reads them.
"""
ENTRY_KEYS_LINE = ('# Entry point blocks (blank-line separated). Keys: id, what, hosts ("<host> from <stage>" separated by "; "), steps',
                   '# Entry point blocks (blank-line separated). Keys: id, what, hosts ("<host>" separated by "; "), steps')
FROM_STAGE = re.compile(r" from S[0-9A-Z]+(?=;|$)")
# C-STK-R1 3 (C-INSTALL-PLAN G4): temperd runs as its own static system user `temperd`, not `temper`; the frozen row says `User=temper`.
# (exact frozen line, replacement); each occurs exactly once inside the `id: temperd` block.
TEMPERD_LINES = [("what: `temperd.service`, a system unit with `User=temper`, `NoNewPrivileges=yes`",
                  "what: `temperd.service`, a system unit with `User=temperd` (its own static system user, C-INSTALL-PLAN G4), `NoNewPrivileges=yes`"),
                 ("fence: `NoNewPrivileges=yes`: sudo's setuid bit does not apply, so no `sudo temper-gate` from it",
                  "fence: uid `temperd`, not `temper`: a job (uid `temper`) cannot read its environ or its 0600 key (G4); `NoNewPrivileges=yes`: sudo's setuid bit does not apply, so no `sudo temper-gate` from it"),
                 ("enforcer: the kernel (no_new_privs); systemd",
                  "enforcer: the kernel (DAC on uid `temperd`; no_new_privs); systemd")]


def entry_points(text):
    head_end = text.find(ENTRY_HEAD_END)
    if not text.startswith("# entry-points.rows:") or head_end < 0:
        sys.exit("derive: entry-points.rows header is not the frozen one")
    out = []
    dropped = 0
    maps = 0
    after_run = False
    for line in (ENTRY_HEAD + text[head_end:]).split("\n"):
        if line.startswith("first-act: "):
            dropped += 1
            after_run = True
        elif line.startswith("map: "):
            maps += 1
            after_run = True
        elif after_run and line == "":
            after_run = False
        else:
            after_run = False
            out.append(line)
    if dropped != 3:
        sys.exit("derive: %d first-act lines, want 3" % dropped)
    if maps != 3:
        sys.exit("derive: %d map lines, want 3" % maps)
    text = "\n".join(out)
    if text.count(ENTRY_KEYS_LINE[0]) != 1:
        sys.exit("derive: the entry keys comment line is not in the frozen header exactly once")
    text = text.replace(*ENTRY_KEYS_LINE)
    lines = text.split("\n")
    stripped = 0
    for n, line in enumerate(lines):
        if line.startswith("hosts: "):
            parts = [FROM_STAGE.sub("", p) for p in line.split("; ")]
            lines[n] = "; ".join(parts)
            stripped += line.count(" from S")
    if stripped != 13:
        sys.exit("derive: %d from-stage parts, want 13" % stripped)
    blocks = "\n".join(lines).split("\n\n")
    at = [n for n, b in enumerate(blocks) if b.startswith("id: temperd\n")]
    if len(at) != 1:
        sys.exit("derive: %d temperd blocks, want 1" % len(at))
    block = blocks[at[0]].split("\n")
    for old, new in TEMPERD_LINES:
        if block.count(old) != 1:
            sys.exit("derive: temperd line %r occurs %d times in its block, want 1" % (old, block.count(old)))
        block[block.index(old)] = new
    blocks[at[0]] = "\n".join(block)
    return "\n\n".join(blocks)


def main(argv):
    if argv == ["--ids"]:
        print("\n".join(DROPPED + DROPPED_ROWS))
        return
    if len(argv) != 2:
        sys.exit(__doc__)
    src, out = argv
    os.makedirs(out, exist_ok=True)
    files = {"host-gates.rows": host_gates(read(os.path.join(src, "host-gates.rows"))),
             "entry-points.rows": entry_points(read(os.path.join(src, "entry-points.rows")))}
    for name, text in files.items():
        with open(os.path.join(out, name), "wb") as f:
            f.write(text.encode("utf-8"))


if __name__ == "__main__":
    main(sys.argv[1:])
