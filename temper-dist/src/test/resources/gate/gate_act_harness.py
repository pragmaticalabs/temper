"""Test seam for the ACT form of ops/v2/gate/temper-gate (design 13.4.4 steps 1-7).
The write trap (write_trap.py) is installed for the whole run.
usage: gate_act_harness.py <gate file> <fixture root> <config json> <gate args...>
config: self_pid, owner ("root-as-self" | "other"), uid (the caller's uid), sudo_uid (a string, or null for "no SUDO_UID"),
exec ("record" | "real"), log (the file a recorded exec is appended to), systemd_run (the program a real exec replaces the process with).
Imports the installed file by path and calls main() with an Env over the fixture root. "record" replaces the one exec call
with a recorder that appends one block of lines (path, argv, env, limit ... end) (the observable seam: no line, no exec). "real" lets the gate's own exec run, over a
fixture program standing in for systemd-run, after this harness set a hostile starting state: umask 077, fd 9 open, cwd = the
fixture root. The installed file takes none of this."""
import importlib.machinery
import importlib.util
import json
import os
import sys

sys.dont_write_bytecode = True
gate_path, root, config_text = sys.argv[1:4]
config = json.loads(config_text)
loader = importlib.machinery.SourceFileLoader("temper_gate", gate_path)
spec = importlib.util.spec_from_loader("temper_gate", loader)
gate = importlib.util.module_from_spec(spec)
loader.exec_module(gate)
# The registry U1/U2 fill is empty in the installed file; the fixture registers its reaching rows' evaluators (each takes no argument):
# they hold on every fixture host, and `residue-row` never does.
gate.CONDITIONS.update({"reboot": lambda: [], "login-cap-oom": lambda: [], "c7": lambda: [], "system-cap-oom": lambda: [],
                        "residue-row": lambda: ["a residue line"], "residue-frag": lambda: ["a residue line"]})
trap_loader = importlib.machinery.SourceFileLoader("write_trap", os.path.join(os.path.dirname(os.path.abspath(__file__)), "write_trap.py"))
trap = importlib.util.module_from_spec(importlib.util.spec_from_loader("write_trap", trap_loader))
trap_loader.exec_module(trap)
mine = os.stat(root)
ids = (mine.st_uid, mine.st_gid) if config["owner"] == "root-as-self" else (mine.st_uid + 1, mine.st_gid + 1)
trap.install([config["log"]])
if config.get("selftest"):  # the instrument's control: each of these must end in the trap
    selftest = config["selftest"]
    if selftest == "open":
        open(os.path.join(root, "selftest"), "w")
    elif selftest == "append":
        open(os.path.join(root, "etc", "temper", "ledger"), "a")
    elif selftest == "rename":
        os.rename(os.path.join(root, "etc", "temper", "ledger"), os.path.join(root, "ledger.moved"))
    elif selftest == "unlink":
        os.unlink(os.path.join(root, "etc", "temper", "ledger"))
    elif selftest == "osopen":
        os.open(os.path.join(root, "etc", "temper", "ledger"), os.O_WRONLY)
env = gate.Env(root=root, systemctl=os.path.join(root, "systemctl"), owner=ids, self_pid=config["self_pid"])
env.prefix = os.path.join(root, "opt", "gate-tree")  # the install prefix the gate must sit under (C-V2-LAYOUT); an attribute, like lib_top
env.lib_top = root  # the lib's ancestors are checked up to the fixture root (a test cannot own /tmp)
env.uid = config["uid"]
env.environ = {} if config["sudo_uid"] is None else {"SUDO_UID": config["sudo_uid"]}
if config["exec"] == "record":
    def record(path, argv, environment, limits):
        with open(config["log"], "a") as log:
            log.write("path %s\n" % path)
            log.writelines("argv %s\n" % token for token in argv)
            log.writelines("env %s=%s\n" % item for item in sorted(environment.items()))
            log.writelines("limit %s %d %d\n" % (name, soft, hard) for name, (soft, hard) in sorted(limits.items()))
            log.write("end\n")
    env.execve = record
else:
    env.systemd_run = config["systemd_run"]
    os.umask(0o077)
    os.chdir(root)
    fd = os.open(os.path.join(root, "etc", "passwd"), os.O_RDONLY)
    os.dup2(fd, 9, inheritable=True)
# "<NUL>" in an argument stands for a NUL byte: a process argv cannot carry one, the in-process main() can (the gate's own screen must).
sys.exit(gate.main(["temper-gate"] + [a.replace("<NUL>", "\x00") for a in sys.argv[4:]], env))
