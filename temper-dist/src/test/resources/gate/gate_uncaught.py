"""An uncaught failure inside the gate (A6b of C-V227-R1): one step of the check form is replaced by one that raises, and `main` runs.
usage: gate_uncaught.py <gate file> <fixture root> <case>; the process exit code is main's (or the interpreter's, on a traceback).
cases: oserror, decode, bug, interrupt."""
import importlib.machinery
import importlib.util
import os
import sys

gate_path, root, case = sys.argv[1:4]
loader = importlib.machinery.SourceFileLoader("temper_gate", gate_path)
spec = importlib.util.spec_from_loader("temper_gate", loader)
gate = importlib.util.module_from_spec(spec)
loader.exec_module(gate)
mine = os.stat(root)
env = gate.Env(root=root, systemctl=root + "/systemctl", owner=(mine.st_uid, mine.st_gid), self_pid=4000)
RAISES = {"oserror": OSError(5, "boom\nsecond line"), "decode": UnicodeDecodeError("utf-8", b"\xff", 0, 1, "invalid start byte"),
          "bug": KeyError("missing"), "interrupt": KeyboardInterrupt()}


def boom(*args, **kwargs):
    raise RAISES[case]


gate.read_sources = boom
sys.exit(gate.main(["temper-gate", "--check", "drift-read"], env))
