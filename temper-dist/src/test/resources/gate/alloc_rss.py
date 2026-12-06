"""Measures `ops/v2/gate/lib/alloc`: runs it the way the installed file runs (`python3 -I -S <script> <args>`) as a child and prints
`rc=<exit code> rss_kib=<the child's peak resident set, KiB> out=<stdout bytes> err=<stderr bytes>`.
usage: alloc_rss.py <script> <args...>   (Linux: ru_maxrss is KiB)"""
import resource
import subprocess
import sys

done = subprocess.run(["python3", "-I", "-S", sys.argv[1]] + sys.argv[2:], capture_output=True, check=False)
print("rc=%d rss_kib=%d out=%d err=%d" % (done.returncode, resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss, len(done.stdout), len(done.stderr)))
