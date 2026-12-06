"""The walk of the lib's ancestors (ruling C-V227-R1-Q): the gate's checked code reader called directly with an explicit top.
usage: gate_lib_top.py <gate file> <fixture root> <top>; reads `<prefix>/lib/ledger_form.py`, the prefix being the gate's grandparent directory (C-V2-LAYOUT); prints `state=read` or `refuse <code> <reason>`."""
import importlib.machinery
import importlib.util
import os
import sys

gate_path, root, top = sys.argv[1:4]
loader = importlib.machinery.SourceFileLoader("temper_gate", gate_path)
spec = importlib.util.spec_from_loader("temper_gate", loader)
gate = importlib.util.module_from_spec(spec)
loader.exec_module(gate)
mine = os.stat(root)
source = os.path.join(os.path.dirname(os.path.dirname(os.path.realpath(gate_path))), "lib", "ledger_form.py")
try:
    print("state=" + gate.host_read(gate.CODE, (source, top), (mine.st_uid, mine.st_gid))[0])
except gate.Refusal as r:
    print("refuse %d %s" % (r.code, r.reason))
