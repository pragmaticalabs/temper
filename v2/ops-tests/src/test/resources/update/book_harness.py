"""book_harness.py UPDATE SEAM: in_flight of temper-update (loaded from UPDATE) over the fake root of SEAM, where the ticket directory `bbbbbbbbbbbb` VANISHES between the listing of the book and its scan (os.listdir is wrapped)."""
import importlib.machinery
import importlib.util
import json
import os
import shutil
import sys

sys.dont_write_bytecode = True  # see parse_harness.py


def load(name, path):
    loader = importlib.machinery.SourceFileLoader(name, path)
    module = importlib.util.module_from_spec(importlib.util.spec_from_loader(name, loader))
    loader.exec_module(module)
    return module


update, seam = sys.argv[1:3]
u = load("temper_update_under_test", update)
ctx = u.Ctx(json.load(open(seam)))
real = os.listdir
book = ctx.p("/home/temper/.temper/tickets")


def listing(path):
    names = real(path)
    if isinstance(path, int) and "bbbbbbbbbbbb" in names:
        shutil.rmtree(os.path.join(book, "bbbbbbbbbbbb"))  # the ticket seals and goes after the book was listed
    return names


os.listdir = listing
print("FLIGHT " + json.dumps(u.in_flight(ctx)))
