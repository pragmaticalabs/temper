# Test entry (python3 -IS entry.py controller|terms ARGS): runs the temper-install fragment as one script, __file__ naming the final
# location ops/v2/install/temper-install so the fragment finds ../lib/root-io. It is NOT a dispatcher: it picks nothing; the skeleton owns that.
import os
import sys

here = os.path.dirname(os.path.abspath(__file__))
glob = {"__name__": "temper_install", "__file__": os.path.join(here, "temper-install")}
path = os.path.join(here, "temper-install-controller.py-fragment")
exec(compile(open(path).read(), path, "exec"), glob)
sys.exit(glob["run"](sys.argv[1:]))
