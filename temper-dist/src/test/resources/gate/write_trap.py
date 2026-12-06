"""The write trap (B2, C-BB2-LEDGER-PATH): a Python audit hook the gate harnesses install after the gate is loaded. The gate writes
nothing (design 13.4.4: only root install acts append the ledger), so any open for writing, rename, unlink or other change to the
file system while `main` runs ends the process with exit 99 and `WRITE-TRAP <event> <args>` on stderr. `allow` names the files a
harness itself may write (its exec record, /dev/null for a child's stdin)."""
import os
import sys

WRITE_FLAGS = os.O_WRONLY | os.O_RDWR | os.O_APPEND | os.O_CREAT | os.O_TRUNC
CHANGES = frozenset(("os.rename", "os.remove", "os.rmdir", "os.truncate", "os.mkdir", "os.chmod", "os.chown", "os.symlink", "os.link",
                     "os.mkfifo", "os.mknod", "os.utime", "shutil.copyfile", "shutil.copymode", "shutil.copystat", "shutil.move",
                     "shutil.rmtree", "shutil.copytree", "shutil.chown"))


def install(allow):
    allowed = frozenset(allow) | {os.devnull}

    def hook(event, args):
        if event == "open":
            path, mode, flags = args
            writes = bool(flags & WRITE_FLAGS) if isinstance(flags, int) else False
            writes = writes or (isinstance(mode, str) and any(c in mode for c in "wax+"))
            if writes and str(path) not in allowed:
                trap(event, args)
        elif event in CHANGES:
            trap(event, args)

    def trap(event, args):
        os.write(2, ("WRITE-TRAP %s %r\n" % (event, args)).encode())
        os._exit(99)

    sys.addaudithook(hook)
