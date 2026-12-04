#!/usr/bin/env python3
"""derive.py <frozen-dir> <out-dir> | derive.py --ids

The gate's data files under the big-bang plan (bigbang-plan.md §1 "rows/host-gates.rows, v1 rows", §2 G3; C-BB-PLAN §5.3):
the frozen r13j rows (frozen-r13j/, byte copies) minus the ten dropped row ids, plus hosts.map as `<block> <v2alias> <v2uid>`.
Nothing here is a hand edit: the output files are exactly this script's output, and RowsPinTest runs it and compares.

  host-gates.rows  : every block whose `id:` is dropped removed (block + its blank-line separator), then PROSE applied
  host-steps.rows  : every `step:` line whose row (last field) is a dropped id removed
  entry-points.rows: byte copy (it names none of the ids; its `map:` lines stay the frozen five-column form)
  hosts.map        : from entry-points.rows' `map:` lines, columns 1, 4, 5 (block, v2 alias, v2 `id -un`)

stdlib only; a drop or substitution that finds nothing (or twice) is an error, so the table cannot go stale unnoticed.
"""
import os
import sys

DROPPED = ["sockwatch-stop", "aether-terminate", "v1-closed-read", "controller-hosts-read", "v1-controller-restart",
           "kiln-stop", "temper-pg-recreate", "s3a-rollback", "temperd-stop", "unseed"]

# A surviving row's prose that names a dropped row: (exact text, replacement). Each must occur exactly once.
PROSE = [(", and `unseed` leaves them", "")]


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
        if bid in DROPPED:
            seen.append(bid)
        else:
            keep.append(chunk)
    missing = [i for i in DROPPED if seen.count(i) != 1]
    if missing:
        sys.exit("derive: dropped ids not found exactly once as a block: %s" % missing)
    if chunks[-1] is not keep[-1]:
        sys.exit("derive: the last block is dropped; the file's final newline would move")
    out = "\n\n".join(keep)
    for old, new in PROSE:
        if out.count(old) != 1:
            sys.exit("derive: prose %r occurs %d times, want 1" % (old, out.count(old)))
        out = out.replace(old, new)
    return out


def host_steps(text):
    kept = []
    dropped = 0
    for line in text.split("\n"):
        if line.startswith("step: ") and line.rsplit(" | ", 1)[-1] in DROPPED:
            dropped += 1
        else:
            kept.append(line)
    if dropped == 0:
        sys.exit("derive: no step names a dropped id")
    return "\n".join(kept)


def hosts_map(entry_text):
    lines = []
    for line in entry_text.split("\n"):
        if line.startswith("map: "):
            block, v1, v2 = [p.strip() for p in line[5:].split(" | ")]
            lines.append("%s %s" % (block, v2))
    if not lines:
        sys.exit("derive: entry-points.rows has no map line")
    return "".join(l + "\n" for l in lines)


def main(argv):
    if argv == ["--ids"]:
        print("\n".join(DROPPED))
        return
    if len(argv) != 2:
        sys.exit(__doc__)
    src, out = argv
    os.makedirs(out, exist_ok=True)
    entry = read(os.path.join(src, "entry-points.rows"))
    files = {"host-gates.rows": host_gates(read(os.path.join(src, "host-gates.rows"))),
             "host-steps.rows": host_steps(read(os.path.join(src, "host-steps.rows"))),
             "entry-points.rows": entry,
             "hosts.map": hosts_map(entry)}
    for name, text in files.items():
        with open(os.path.join(out, name), "wb") as f:
            f.write(text.encode("utf-8"))


if __name__ == "__main__":
    main(sys.argv[1:])
