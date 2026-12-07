#!/usr/bin/env python3
# Fake ~/tools/bb-build for BbMutateIT: argv = <checkout> <mvn args...>. Fabricates surefire XML per module of
# $HOME/scenario.json, in reactor order. A module is "mutated" when <module>/src/f.txt contains MUT. A mutated module's first
# testcase fails unless the module has a fault: zero (suite for the class, no testcases), otherclass (suite of another class),
# stale (writes nothing), stale2 (writes nothing for a mutant whose text holds MUT2: the earlier mutant's failing report stays), inert (mutated, but its tests pass). A module with "breaks":[names] ALSO fails its first testcase when any
# listed module is mutated (a change in another file breaking this module's test: the #97 cross-file shape).
# A module's "failN":N makes its first N testcases fail instead of the first one (the #100 truncation shape). A module's "asError":true writes the
# failing testcase's verdict as an <error> element (a test that threw) instead of <failure> (an assertion).
# Top-level "ignoreFailures":true makes rc 0 although testcases fail (testFailureIgnore).
# More scenario keys: "refuseWhen":N makes the call exit 1 (bb-build refused, no build runs) when exactly N modules are mutated;
# "rcWhen":N forces rc 1 (reports untouched) when exactly N modules are mutated; fault "compileerr" (mutated, tests pass) puts a
# COMPILATION ERROR into .bb/build.log; fault "hang" (mutated) starts, then never ends (no rc) until its detached child exits;
# fault "bounded" (mutated) is stopped by bb-build's bound runner: rc 124, no results;
# fault "exit124" (mutated, tests pass) ends by ITSELF with rc 124 (a job whose own exit status is 124, no bound hit: its ticket carries job_end=);
# fault "nostart" never starts at all. A ticket file T1 is written under $HOME/work/queue (running/), as bb-build's does: "bounded" with
# bound_hit=, "exit124" with job_end=. A hung job is a detached child that sleeps 20 s, so bb-mutate must kill the build by its bound.
# Fault "boundeddone" is "bounded" in the production order: bb-build writes .bb/rc 124 while the ticket (with bound_hit=) is still in running/, then its
# waiter moves the ticket to done/ (state=done); the fake does both before it exits, so bb-mutate reads the ticket from done/ only.
# Top-level "mvnSecs":N makes .bb/start read N seconds before now (a fake clock: the control's Maven time is exactly N s: the run's one clock read gives start = clock - N and, in the normal ending, end = clock; the "bounded"/"boundeddone" endings still read the real clock).
# A module with a failed or skipped dependency is skipped; without -fae every module after a failure is. -Dmaven.test.failure.ignore=true (#162) makes a
# failing testcase leave its module green for the reactor: nothing is skipped after it and rc stays 0 (as surefire's testFailureIgnore does).
# #167: a call with `test-compile` in its args is the compile preflight: no report, its own log compile.log (`[mutated] args cp=<BB_NO_CP_RECORD>`), so
# builds.log, bounds.log and via.log stay the test builds'; rc 0 and BUILD SUCCESS, unless a mutated module has fault "nocompile" (rc 1, a COMPILATION
# ERROR in .bb/build.log, as with the other faults the same module's test builds fail too); a compile call with a -Dtest=/-Dit.test= selector ends rc 19 as
# the real bb-build's ZERO-TESTCASE REFUSAL does; "coldM2":true makes a compile call with -o fail (rc 1, dependency not resolvable offline), online it passes;
# "compileBroken":"compile"|"deps"|"quiet" makes EVERY compile call fail (the unmutated tree too) with a COMPILATION ERROR / a dependency resolution failure / a COMPILATION ERROR line under rc 0;
# fault "nocompilequiet" (mutated) puts a COMPILATION ERROR line into a compile call's log under rc 0;
# "compileRc":N ends every compile call with rc N and no compiler line (bb-build infrastructure: 5, 9, 19, 137); "refuseCompile":true / "refuseClean":true makes such a call exit 1 (bb-build refused); "compileNostart":true makes it print a ticket and never start.
# #167 round 2: fault "nobuild" (mutated) fails a compile call with rc 1 and a non-compiler [ERROR] line (an enforcer rule); fault "quietfail" (mutated) fails it with rc 1 and NO
# [ERROR] line; "compileHang":true starts a compile call and never ends it (a detached child sleeps 20 s, as fault "hang" does); "commitAway":"<file>" makes the first
# compile call of a mutated tree commit that file with its text changed (an out-of-band change of the checkout between validation and apply).
# Fault "stop" (mutated): the module fails without a report (a non-test build failure) and its dependents are skipped. Every build.log ends with a
# Reactor Summary of SUCCESS / FAILURE / SKIPPED lines as Maven prints it. args.log: one `[mutated] args` line per test build.
import json, os, subprocess, sys, time

co, args = sys.argv[1], sys.argv[2:]
home = os.environ["HOME"]
sc = json.load(open(home + "/scenario.json"))
b = co + "/.bb"
os.makedirs(b, exist_ok=True)
time.sleep(0.05)
fae = "-fae" in args
mutated = [m["name"] for m in sc["modules"] if "MUT" in open(f"{co}/{m['name']}/src/f.txt").read()]
if "test-compile" in args:
    if sc.get("refuseCompile") or (sc.get("refuseClean") and not mutated):  # refuseClean: only the build of the unmutated tree is refused
        sys.stderr.write("bb-build: refused\n")
        sys.exit(1)
    for f in ("rc", "end", "start"):
        if os.path.exists(b + "/" + f):
            os.remove(b + "/" + f)
    if sc.get("compileNostart"):  # the preflight call is accepted but its build never starts: only the driver's queue wait can end it
        print("ticket=T1")
        sys.exit(0)
    mf = [m.get("fault") for m in sc["modules"] if m["name"] in mutated]
    if sc.get("commitAway") and mutated and "ok" in open(co + "/" + sc["commitAway"]).read():
        t = open(co + "/" + sc["commitAway"]).read()
        open(co + "/" + sc["commitAway"], "w").write(t.replace("ok", "gone"))
        subprocess.run(["git", "-C", co, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-qm", "away", "--", sc["commitAway"]], check=True)
    if sc.get("compileHang"):  # a compile build that starts and never ends: only the driver's --timeout can end it
        open(b + "/start", "w").write(str(int(time.time())) + "\n")
        print("ticket=T1", flush=True)
        if os.fork():
            os._exit(0)
        os.setsid()
        os.chdir("/")
        nul = os.open(os.devnull, os.O_RDWR)
        for fd in (0, 1, 2):
            os.dup2(nul, fd)
        time.sleep(20)
        os._exit(0)
    nc = "nocompile" in mf
    nq = "nocompilequiet" in [m.get("fault") for m in sc["modules"] if m["name"] in mutated]  # a compiler error in the log under rc 0 (failOnError=false)
    sel = [a for a in args if a.startswith(("-Dtest=", "-Dit.test="))]
    broken, crc = sc.get("compileBroken"), sc.get("compileRc")  # broken: EVERY compile build fails, mutated or not; crc: ends with that rc, no compiler line
    log = "[ERROR] COMPILATION ERROR :\n[ERROR] /x/F.java:[3,9] cannot find symbol\n[ERROR] BUILD FAILURE\n" if nc or nq or broken in ("compile", "quiet") else "BUILD SUCCESS\n"
    rc = 1 if nc or broken in ("compile", "deps") else 0
    if "nobuild" in mf:  # a build failure that is no compiler error: an enforcer rule of the mutated module
        log, rc = "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-enforcer-plugin:3.5.0:enforce (x) on project A: Rule 0 failed\n[ERROR] BUILD FAILURE\n", 1
    if "quietfail" in mf:  # rc 1 and not one [ERROR] line in the log
        log, rc = "BUILD FAILURE\n", 1
    if broken == "deps" or (sc.get("coldM2") and "-o" in args):  # a dependency Maven cannot resolve: offline, a cold .m2-local lacks it; online it is fetched
        log, rc = "[ERROR] Failed to execute goal on project A: Could not resolve dependencies for project A: Cannot access central in offline mode\n", 1
    if crc:
        log, rc = "[ERROR] bb-build: infrastructure rc %d\n" % crc, crc
    if sel and rc == 0:  # the real bb-build's ZERO-TESTCASE REFUSAL: a green job whose selected classes ran 0 testcases ends rc 19; test-compile runs none
        log, rc = "BUILD SUCCESS\n[ERROR] bb-build: refused rc 0 -> 19: selected class(es) ran 0 testcases: " + ",".join(sel) + "\n", 19
    open(b + "/start", "w").write(str(int(time.time())) + "\n")
    open(home + "/compile.log", "a").write("[" + ",".join(mutated) + "] " + " ".join(args) + " cp=" + os.environ.get("BB_NO_CP_RECORD", "<unset>") + "\n")
    open(b + "/build.log", "w").write(log)
    open(b + "/end", "w").write(str(int(time.time())) + "\n")
    open(b + "/rc", "w").write("%d\n" % rc)
    print("ticket=T1")
    sys.exit(0)
if sc.get("refuseWhen") == len(mutated):
    sys.stderr.write("bb-build: refused\n")
    sys.exit(1)
for f in ("rc", "end", "start"):  # as bb-build's call does: what .bb holds from here on is this build's
    if os.path.exists(b + "/" + f):
        os.remove(b + "/" + f)
faults = [m.get("fault") for m in sc["modules"] if m["name"] in mutated]
clock = int(time.time())  # read ONCE: with "mvnSecs" both .bb/start and .bb/end derive from it, so a second boundary during the fake's run cannot add 1 s
if "nostart" not in faults:
    open(b + "/start", "w").write(str(clock - sc.get("mvnSecs", 0)) + "\n")
open(home + "/builds.log", "a").write("[" + ",".join(mutated) + "] " + str(fae).lower() + "\n")
open(home + "/args.log", "a").write("[" + ",".join(mutated) + "] " + " ".join(args) + "\n")
ign = "-Dmaven.test.failure.ignore=true" in args
open(home + "/bounds.log", "a").write(os.environ.get("BB_MUTANT_BOUND", "<unset>") + " " + os.environ.get("BB_ORDER_AT", "<unset>") + "\n")
open(home + "/via.log", "a").write(os.environ.get("BB_VIA", "<unset>") + "\n")
def ticket(line):
    d = os.environ.get("BB_TEST_QUEUE_ROOT", home + "/work/queue") + "/running"
    os.makedirs(d, exist_ok=True)
    open(d + "/T1", "w").write("id=T1\nstate=running\n" + line + "\n")

if "boundeddone" in faults:
    ticket("bound_hit=%d" % time.time())
    open(b + "/end", "w").write(str(int(time.time())) + "\n")
    open(b + "/rc", "w").write("124\n")
    q = os.environ.get("BB_TEST_QUEUE_ROOT", home + "/work/queue")
    os.makedirs(q + "/done", exist_ok=True)
    os.rename(q + "/running/T1", q + "/done/T1")  # the waiter's to_done, after the rc
    print("ticket=T1")
    sys.exit(0)
if "bounded" in faults:
    ticket("bound_hit=%d" % time.time())
    open(b + "/end", "w").write(str(int(time.time())) + "\n")
    open(b + "/rc", "w").write("124\n")
    print("ticket=T1")
    sys.exit(0)
if "hang" in faults or "nostart" in faults:
    print("ticket=T1", flush=True)
    if os.fork():
        os._exit(0)
    os.setsid()
    os.chdir("/")
    nul = os.open(os.devnull, os.O_RDWR)
    for fd in (0, 1, 2):
        os.dup2(nul, fd)
    time.sleep(20)
    os._exit(0)
open(b + "/build.log", "w").write("COMPILATION ERROR\n" if "compileerr" in faults else "BUILD SUCCESS\n")
bad, rc, summary = set(), 0, []
for m in sc["modules"]:
    n = m["name"]
    if any(d in bad for d in m.get("deps", [])) or (bad and not fae):
        bad.add(n)
        summary.append(f"[INFO] {n} ........................ SKIPPED")
        continue
    mut, fault = n in mutated, m.get("fault")
    if mut and fault == "stop":
        bad.add(n)
        rc = 1
        summary.append(f"[INFO] {n} ........................ FAILURE [  1.0 s]")
        continue
    d = f"{co}/{n}/target/surefire-reports"
    os.makedirs(d, exist_ok=True)
    cls = m["class"]
    if mut and fault == "stale":
        continue
    if mut and fault == "stale2" and "MUT2" in open(f"{co}/{n}/src/f.txt").read():
        continue  # #162 I4: writes nothing for the mutant whose text holds MUT2, so the failing report of an earlier mutant (MUT) stays on disk, older than this build
    if mut and fault == "zero":
        cases = []
    else:
        if mut and fault == "otherclass":
            cls = "Other" + cls
        cases = [(cls, c) for c in m["cases"]]
    fail = (mut and (not fault or fault == "stale2")) or any(x in mutated for x in m.get("breaks", []))
    body = "".join(f'<testcase classname="{c}" name="{t}">' + (("<error message=\"x\"/>" if m.get("asError") else "<failure message=\"x\"/>") if fail and i < m.get("failN", 1) else "") + "</testcase>"
                   for i, (c, t) in enumerate(cases))
    open(f"{d}/TEST-{cls}.xml", "w").write(f'<testsuite name="{cls}" tests="{len(cases)}">{body}</testsuite>')
    summary.append(f"[INFO] {n} ........................ " + ("FAILURE [  1.0 s]" if fail and not ign else "SUCCESS [  1.0 s]"))
    if fail and not ign:
        bad.add(n)
        rc = 1
open(b + "/build.log", "a").write("[INFO] Reactor Summary:\n" + "\n".join(summary) + "\n")
if "exit124" in faults:
    ticket("job_end=%d" % time.time())
    rc = 124
open(b + "/end", "w").write(str(clock if "mvnSecs" in sc else int(time.time())) + "\n")
open(b + "/rc", "w").write(f"{1 if sc.get('rcWhen') == len(mutated) else 0 if sc.get('ignoreFailures') else rc}\n")
print("ticket=T1")
