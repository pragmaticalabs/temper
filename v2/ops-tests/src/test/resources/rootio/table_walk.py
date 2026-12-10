"""Walks root-io's HOST_EXEC (C-STK-R1 1): every slot of every row is a literal or a reference to a NAMED constant set (Pin), and the runner
accepts no value off them. Loaded under python3 -I -S, as root-io itself runs; the runner's own check (argv_allowed) is what is probed.
  table_walk.py walk ROOT_IO NAMES_FILE        every row: no open slot; every slot refuses each widening value
  table_walk.py mirror ROOT_IO TEMPER_INSTALL  the installer's constants are the members of the pins (one value each), and its HOST_ID is HostId's grammar
  table_walk.py port ROOT_IO NAMES_FILE        the pins hold exactly one v2 pg port, and it is not v1's
Prints OK, or one line per finding."""
import ast
import sys

mode, root_io, other = sys.argv[1], sys.argv[2], sys.argv[3]
ns = {"__name__": "table_walk"}
with open(root_io, "rb") as f:
    exec(compile(f.read(), root_io, "exec"), ns)
table, pins, Pin, Figure, HostId = ns["HOST_EXEC"], ns.get("PINS"), ns.get("Pin"), ns.get("Figure"), ns.get("HostId")
bad = []
REGEX = set("[]\\|*+?")
WIDEN = ["sshd.service", "ssh.service", "stop", "/etc/shadow", "/", "http://127.0.0.1:2375/containers/json", "temper-pg", "127.0.0.1:55432:5432", "55432",
         "evil@sha256:" + "0" * 64, "postgres:16", "root", ".*", "", "x"]


def values():
    with open(other, "rb") as f:
        return ns["pin_values"](f.read())


if pins is None or Pin is None or "argv_allowed" not in ns or "pin_values" not in ns:
    bad.append("NO-PINS: root-io defines no named constant sets (PINS, Pin, pin_values, argv_allowed): its slots are patterns")
    for tool, rows in table.items():
        for i, row in enumerate(rows):
            for j, slot in enumerate(row):
                if isinstance(slot, str) and REGEX & set(slot):
                    bad.append("OPEN %s row %d slot %d: pattern %r" % (tool, i, j, slot))
elif mode == "walk":
    vals = values()
    figures = []
    hostids = []
    for tool, rows in table.items():
        for i, row in enumerate(rows):
            canon = []
            for j, slot in enumerate(row):
                if isinstance(slot, Pin):
                    if not vals.get(slot.name):
                        bad.append("OPEN %s row %d slot %d: Pin(%r) names no set with members" % (tool, i, j, slot.name))
                        canon.append("?")
                    else:
                        canon.append(vals[slot.name][0])
                elif Figure is not None and isinstance(slot, Figure):
                    figures.append((tool, i, j, slot.prefix))
                    canon.append(slot.prefix + "1024")
                elif HostId is not None and isinstance(slot, HostId):
                    hostids.append((tool, i, j, tuple(s for s in row if isinstance(s, str))))
                    canon.append(HostId.PREFIX + "cloudbb-9" + HostId.SUFFIX)
                elif isinstance(slot, str):
                    if REGEX & set(slot):
                        bad.append("OPEN %s row %d slot %d: literal %r reads as a pattern (a class or a wildcard)" % (tool, i, j, slot))
                    canon.append(slot)
                else:
                    bad.append("OPEN %s row %d slot %d: %r is neither a literal nor a Pin" % (tool, i, j, slot))
                    canon.append("?")
            if not ns["argv_allowed"](tool, canon, vals):
                bad.append("ROW %s row %d: its own template %r is refused" % (tool, i, canon))
                continue
            for j, slot in enumerate(row):
                allowed = set(vals.get(slot.name, ())) if isinstance(slot, Pin) else {slot} if isinstance(slot, str) else set()
                for v in WIDEN + [canon[j] + "x", "x" + canon[j]]:
                    if v in allowed or (Figure is not None and isinstance(slot, Figure) and v[len(slot.prefix):].isdigit() and v.startswith(slot.prefix)):
                        continue
                    if HostId is not None and isinstance(slot, HostId) and v.startswith(HostId.PREFIX) and v.endswith(HostId.SUFFIX) \
                            and ns["HOST_ID"].fullmatch(v[len(HostId.PREFIX):-len(HostId.SUFFIX)]):
                        continue
                    if ns["argv_allowed"](tool, canon[:j] + [v] + canon[j + 1:], vals):
                        bad.append("OPEN %s row %d slot %d accepts %r" % (tool, i, j, v))
    # the one non-constant slot kind: the database's memory figure from temper-terms, in the one docker run row, as --memory= and --memory-swap=
    if sorted(p for _, _, _, p in figures) != ["--memory-swap=", "--memory="] or len({(t, i) for t, i, _, _ in figures}) != 1:
        bad.append("FIGURE slots beyond the docker run memory pair: %r" % figures)
    # C-STK-R2: HostId only in the tunnel row (systemctl show -p NeedDaemonReload <frame>), in its fixed frame, and refusing each of the review's arms
    if HostId is not None:
        if [(t, lits) for t, _, _, lits in hostids] != [("systemctl", ("show", "-p", "NeedDaemonReload"))]:
            bad.append("HOSTID slots outside the one tunnel row: %r" % hostids)
        if (HostId.PREFIX, HostId.SUFFIX) != ("temper-tunnel@", ".service") or ns["HOST_ID"].pattern != r"[A-Za-z0-9][A-Za-z0-9._-]{0,62}":
            bad.append("HOSTID frame or grammar is not C-STK-R2's: %r %r %r" % (HostId.PREFIX, HostId.SUFFIX, ns["HOST_ID"].pattern))
        for t, i, j, _ in hostids:
            canon = list(table[t][i][:j]) + [HostId.PREFIX + "cloudbb-9" + HostId.SUFFIX]
            for v in ("sshd.service", "temper-tunnel@-x.service", "temper-tunnel@../x.service", "temper-tunnel@a/b.service",
                      "temper-tunnel@" + "a" * 64 + ".service", "cloudbb-9", "temper-tunnel@.service", "temper-tunnel@cloudbb-9.service\n"):
                if ns["argv_allowed"](t, canon[:j] + [v], vals):
                    bad.append("HOSTID %s row %d accepts %r" % (t, i, v))
elif mode == "port":
    vals = values()
    if len(vals.get("pg_port", ())) != 1 or vals["pg_port"][0] in ("55432", "55433"):
        bad.append("PORT the pins hold %r: exactly one v2 port, never v1's 55432/55433" % (vals.get("pg_port"),))
elif mode == "mirror":
    with open(other, "rb") as f:
        tree = ast.parse(f.read())
    got = {t.id: n.value.value for n in tree.body if isinstance(n, ast.Assign) and isinstance(n.value, ast.Constant) and isinstance(n.value.value, str)
           for t in n.targets if isinstance(t, ast.Name)}
    hid = [n.value.args[0].value for n in tree.body if isinstance(n, ast.Assign) and any(isinstance(t, ast.Name) and t.id == "HOST_ID" for t in n.targets)
           and isinstance(n.value, ast.Call) and n.value.args and isinstance(n.value.args[0], ast.Constant)]
    if HostId is not None and hid != [ns["HOST_ID"].pattern]:
        bad.append("MIRROR temper-install HOST_ID %r but root-io's HostId grammar is %r (C-STK-R2: one grammar)" % (hid, ns["HOST_ID"].pattern))
    for const, pin in (("TEMPERD", "user"), ("UNIT_NAME", "unit"), ("PG", "pg_name"), ("PG_LABEL", "pg_label"), ("PG_IMAGE", "pg_image"),
                       ("HEALTH_URL", "health_url"), ("CONTROLLER", "controller_link")):
        if const not in got:
            bad.append("MIRROR temper-install defines no constant %s (pin %s)" % (const, pin))
        elif (got[const],) != tuple(pins.get(pin, ())):
            bad.append("MIRROR temper-install %s=%r but PINS[%r]=%r" % (const, got[const], pin, pins.get(pin)))
print("\n".join(bad) if bad else "OK")
