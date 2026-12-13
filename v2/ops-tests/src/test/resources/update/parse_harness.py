"""parse_harness.py UPDATE SEAM SHA: conf_parsed of temper-update (loaded from UPDATE) over the fake root of SEAM, whose run directory holds the REAL temper-provision."""
import importlib.machinery
import importlib.util
import json
import sys


def load(name, path):
    loader = importlib.machinery.SourceFileLoader(name, path)
    module = importlib.util.module_from_spec(importlib.util.spec_from_loader(name, loader))
    loader.exec_module(module)
    return module


update, seam, sha = sys.argv[1:4]
u = load("temper_update_under_test", update)
ctx = u.Ctx(json.load(open(seam)))
ctx.run_dir = "/var/lib/temper-update/work/run-x"
try:
    u.conf_parsed(ctx, u.read_conf(ctx), sha)
    print("ACCEPTED")
except u.Refuse as e:
    print("REFUSED " + str(e))  # the verdict is the LAST line: the provisioner's argparse usage text precedes it on stderr
