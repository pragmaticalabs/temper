"""The confinement of the path built from a rows field (A3 of C-V227-R1): `memory_max_path(env, slice)` under the fixture root.
usage: gate_confine.py <gate file> <fixture root> <slice name>; prints `path=<relative to the root>` or `refuse <code> <reason>`."""
import importlib.machinery
import importlib.util
import os
import sys

gate_path, root, name = sys.argv[1:4]
loader = importlib.machinery.SourceFileLoader("temper_gate", gate_path)
spec = importlib.util.spec_from_loader("temper_gate", loader)
gate = importlib.util.module_from_spec(spec)
loader.exec_module(gate)
mine = os.stat(root)
env = gate.Env(root=root, systemctl=root + "/systemctl", owner=(mine.st_uid, mine.st_gid), self_pid=4000)
try:
    print("path=" + os.path.relpath(gate.memory_max_path(env, name), root))
except gate.Refusal as r:
    print("refuse %d %s" % (r.code, r.reason))
