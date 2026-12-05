"""Test seam for ops/v2/gate/temper-gate (design 13.4.4: GateCheckTest calls the evaluator in-process with fixture inputs).
usage: gate_harness.py <gate file> <fixture root> <systemctl path> <self pid> <owner: root-as-self|other> <gate args...>
Imports the installed file by path and calls main() with an Env over the fixture root; the installed file itself takes
no such argument."""
import importlib.machinery
import importlib.util
import os
import sys

gate_path, root, systemctl, self_pid, owner = sys.argv[1:6]
loader = importlib.machinery.SourceFileLoader("temper_gate", gate_path)
spec = importlib.util.spec_from_loader("temper_gate", loader)
gate = importlib.util.module_from_spec(spec)
loader.exec_module(gate)
# "root-as-self": the files' owner is the fixture's own (the test cannot chown to root); "other": anyone else.
mine = os.stat(root)
ids = (mine.st_uid, mine.st_gid) if owner == "root-as-self" else (mine.st_uid + 1, mine.st_gid + 1)
sys.exit(gate.main(["temper-gate"] + sys.argv[6:], gate.Env(root=root, systemctl=systemctl, owner=ids, self_pid=int(self_pid))))
