"""The class table's guard on hole_fits: a hole kind added to HOLES later cannot let a hostile token in, whatever pattern it brings.
usage: gate_class.py <gate file>; registers a kind `word` whose pattern accepts ANY text (`.+`), then prints, one per line, `<token>=<fits>` for
each token below. Every hostile one must read False: the class (in_class) is asked before the kind's own pattern."""
import importlib.machinery
import importlib.util
import sys

sys.dont_write_bytecode = True
loader = importlib.machinery.SourceFileLoader("temper_gate", sys.argv[1])
spec = importlib.util.spec_from_loader("temper_gate", loader)
gate = importlib.util.module_from_spec(spec)
loader.exec_module(gate)
gate.HOLES["word"] = ("pattern", ".+")
for token in ["ok", "a.b", "-rf", "../x", "a/b", "a b", "a\tb", "x..y", "a\x00b", ""]:
    print("%r=%s" % (token, gate.hole_fits(("word", None), token)))
