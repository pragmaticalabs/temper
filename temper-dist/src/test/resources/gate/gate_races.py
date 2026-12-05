"""Races the fixture tree cannot produce: a thing that exists at the first read and is gone at the second (ESRCH on a /proc
read, a cgroup directory removed between its parent's listing and its own). Patches the os calls the gate's one reader makes.
usage: gate_races.py <gate file> <fixture root> <case>; prints `state=<read|absent|refuse N>` or `rc=<exit>`."""
import errno
import importlib.machinery
import importlib.util
import os
import sys

gate_path, root, case = sys.argv[1:4]
loader = importlib.machinery.SourceFileLoader("temper_gate", gate_path)
spec = importlib.util.spec_from_loader("temper_gate", loader)
gate = importlib.util.module_from_spec(spec)
loader.exec_module(gate)
real_open, real_scandir, real_fdopen = os.open, os.scandir, os.fdopen
mine = os.stat(root)
env = gate.Env(root=root, systemctl=root + "/systemctl", owner=(mine.st_uid, mine.st_gid), self_pid=4000)


def failing_open(code, suffix):
    def patched(path, *a, **k):
        if str(path).endswith(suffix):
            raise OSError(code, os.strerror(code))
        return real_open(path, *a, **k)
    return patched


class ReadRaises:
    def __init__(self, code):
        self.code = code

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False

    def read(self):
        raise OSError(self.code, os.strerror(self.code))


def report(call):
    try:
        print("state=" + call()[0])
    except gate.Refusal as r:
        print("state=refuse %d" % r.code)


target = os.path.join(root, "etc", "login.defs")
if case == "open-esrch":
    os.open = failing_open(errno.ESRCH, "login.defs")
    report(lambda: gate.host_read(gate.FILE, target))
elif case == "open-eio":
    os.open = failing_open(errno.EIO, "login.defs")
    report(lambda: gate.host_read(gate.FILE, target))
elif case == "read-esrch":
    os.fdopen = lambda *a, **k: ReadRaises(errno.ESRCH)
    report(lambda: gate.host_read(gate.FILE, target))
elif case == "read-eio":
    os.fdopen = lambda *a, **k: ReadRaises(errno.EIO)
    report(lambda: gate.host_read(gate.FILE, target))
elif case == "subdir-vanishes":
    def scandir(path):
        if str(path).endswith("system.slice"):
            raise FileNotFoundError(errno.ENOENT, "gone")
        return real_scandir(path)
    os.scandir = scandir
    print("rc=%d" % gate.main(["temper-gate", "--check", "reboot"], env))
elif case == "procs-vanish":
    os.open = failing_open(errno.ENOENT, "system.slice/cgroup.procs")
    print("rc=%d" % gate.main(["temper-gate", "--check", "reboot"], env))
else:
    sys.exit("unknown case " + case)
