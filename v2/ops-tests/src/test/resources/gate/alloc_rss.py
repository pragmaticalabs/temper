"""Measures `ops/v2/gate/lib/alloc`.
  alloc_rss.py main <script> <args...>: runs it the way the installed file runs (`python3 -I -S <script> <args>`) as a child and prints
      `rc=<exit code> rss_kib=<the child's peak resident set, KiB> out=<stdout bytes> err=<stderr bytes>` (the exit code and the streams; the
      peak is a loose figure: it counts file pages, which vary from run to run).
  alloc_rss.py limited <address-space bytes> <script> <args...>: as `main`, the child under RLIMIT_AS, so a mapping larger than the limit is refused by the
      kernel deterministically (whatever the host's overcommit setting); prints the same line.
  alloc_rss.py anon <script> <bytes>: runs the script's own `main` in this process with `touch` wrapped to read `RssAnon` (the anonymous resident
      set, exactly what the touched mapping adds; file pages are not in it) while the mapping is alive, and prints
      `rc=<main's return> anon_before_kib=<n> anon_during_kib=<n>`. Linux (/proc/self/status)."""
import resource
import subprocess
import sys


def anon_kib():
    with open("/proc/self/status") as status:
        return int(next(line for line in status if line.startswith("RssAnon:")).split()[1])


def main():
    mode, script, args = sys.argv[1], sys.argv[2], sys.argv[3:]
    if mode == "limited":
        limit, script, args = int(script), args[0], args[1:]
        mode = "main"
    else:
        limit = None
    if mode == "main":
        done = subprocess.run(["python3", "-I", "-S", script] + args, capture_output=True, check=False,
                              preexec_fn=None if limit is None else lambda: resource.setrlimit(resource.RLIMIT_AS, (limit, limit)))
        print("rc=%d rss_kib=%d out=%d err=%d" % (done.returncode, resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss, len(done.stdout), len(done.stderr)))
        return
    with open(script) as source:
        namespace = {"__name__": "alloc"}
        exec(compile(source.read(), script, "exec"), namespace)
    seen = {}
    original = namespace["touch"]

    def measured(size):
        before = anon_kib()
        pages = original(size)
        seen["before"], seen["during"] = before, anon_kib()
        return pages

    namespace["touch"] = measured
    rc = namespace["main"](["alloc"] + args)
    print("rc=%d anon_before_kib=%d anon_during_kib=%d" % (rc, seen.get("before", -1), seen.get("during", -1)))


main()
