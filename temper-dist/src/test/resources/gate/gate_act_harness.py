"""Test seam for the ACT form of ops/v2/gate/temper-gate (design 13.4.4 steps 1-7).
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

gate_path, root, config_text = sys.argv[1:4]
config = json.loads(config_text)
loader = importlib.machinery.SourceFileLoader("temper_gate", gate_path)
spec = importlib.util.spec_from_loader("temper_gate", loader)
gate = importlib.util.module_from_spec(spec)
loader.exec_module(gate)
mine = os.stat(root)
ids = (mine.st_uid, mine.st_gid) if config["owner"] == "root-as-self" else (mine.st_uid + 1, mine.st_gid + 1)
env = gate.Env(root=root, systemctl=os.path.join(root, "systemctl"), owner=ids, self_pid=config["self_pid"])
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
sys.exit(gate.main(["temper-gate"] + sys.argv[4:], env))
