"""Test seam for ops/v2/gate/temper-gate (design 13.4.4: GateCheckTest calls the evaluator in-process with fixture inputs).
usage: gate_harness.py <gate file> <fixture root> <systemctl path> <self pid> <owner: root-as-self|other|other-lib> <gate args...>
Imports the installed file by path and calls main() with an Env over the fixture root; the installed file itself takes
no such argument."""
import importlib.machinery
import importlib.util
import os
import sys

sys.dont_write_bytecode = True
gate_path, root, systemctl, self_pid, owner = sys.argv[1:6]
loader = importlib.machinery.SourceFileLoader("temper_gate", gate_path)
spec = importlib.util.spec_from_loader("temper_gate", loader)
gate = importlib.util.module_from_spec(spec)
loader.exec_module(gate)
# The registry U1/U2 fill is empty in the installed file; the fixture registers its reaching rows' evaluators (each takes no argument):
# they hold on every fixture host, and `residue-row` never does.
gate.CONDITIONS.update({"reboot": lambda: [], "login-cap-oom": lambda: [], "c7": lambda: [], "system-cap-oom": lambda: [],
                        "residue-row": lambda: ["a residue line"]})
trap_loader = importlib.machinery.SourceFileLoader("write_trap", os.path.join(os.path.dirname(os.path.abspath(__file__)), "write_trap.py"))
trap = importlib.util.module_from_spec(importlib.util.spec_from_loader("write_trap", trap_loader))
trap_loader.exec_module(trap)
trap.install([])  # the check form writes nothing either
# "root-as-self": the files' owner is the fixture's own (the test cannot chown to root); "other": anyone else, the gate's lib included;
# "other-lib": the inputs are the fixture's own and the gate's lib belongs to someone else (the lib owner is a plain attribute of the Env).
mine = os.stat(root)
ids = (mine.st_uid, mine.st_gid) if owner in ("root-as-self", "other-lib") else (mine.st_uid + 1, mine.st_gid + 1)
env = gate.Env(root=root, systemctl=systemctl, owner=ids, self_pid=int(self_pid))
env.prefix = os.path.join(root, "opt", "gate-tree")  # the install prefix the gate must sit under (C-V2-LAYOUT); an attribute, like lib_top
env.lib_top = root  # the lib's ancestors are checked up to the fixture root (a test cannot own /tmp); an attribute, so a gate that does not know it ignores it
if owner == "other-lib":
    env.lib_owner = (mine.st_uid + 1, mine.st_gid + 1)
sys.exit(gate.main(["temper-gate"] + sys.argv[6:], env))
