"""Prints every file `seed-host` writes, from the real script: one line per file, `<path> TAB <base64 of the bytes>`.
argv: <seed-host> <docker data root> <Q> <L> <S> <S_min> <t_L>. The rows and their bytes are seed-host's own (ROWS, content); nothing is written on the host."""
import base64
import importlib.util
import sys
import types
from importlib.machinery import SourceFileLoader

sys.dont_write_bytecode = True  # no __pycache__ beside the script
loader = SourceFileLoader("seed_host", sys.argv[1])
spec = importlib.util.spec_from_loader("seed_host", loader)
seed_host = importlib.util.module_from_spec(spec)
loader.exec_module(seed_host)
ctx = types.SimpleNamespace(docker_root=sys.argv[2])
terms = dict(zip(("Q", "L", "S", "S_min", "t_L"), map(int, sys.argv[3:8])))
for row in seed_host.ROWS:
    if row.kind == "file":
        print(row.path + "\t" + base64.b64encode(seed_host.content(ctx, row, terms).encode()).decode())
