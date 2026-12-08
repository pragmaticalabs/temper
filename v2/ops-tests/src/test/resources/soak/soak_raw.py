#!/usr/bin/python3 -I
"""Test resource: writes a baseline `raw/` set that passes every soak-verdict row, and breaks ONE row on request.

usage: soak_raw.py <raw-dir> [<row>]     (<row> is a verdict row id such as R4 or R14b; none = the all-pass set)

This file is the executable statement of the raw/ formats (soak-design 3, 4): every file is TSV without a header.
 params.tsv       key value
 events.tsv       t name detail           names: aged_restart agent_kill outage_start outage_end
 polls.tsv        t answer_seq last_poll
 tickets-60s.tsv  t n
 proc-10s.tsv     t proc pid rss_kb hwm_kb threads fds utime stime syscr syscw rchar      proc: agent temperd pg
 cg-10s.tsv       t cgroup current peak high max oom oom_kill usec
 host-10s.tsv     t us sy io idle load1 memavail_kb psi_cpu psi_io psi_mem
 disk-60s.tsv     t used_pct used_bytes
 submits.tsv      row id class t cli_exit answer         id is - when the submit was refused
 results.tsv      id class state rc cause accepted started ended uploaded
 waits.tsv        id ended returned
 cancels.tsv      id cancel_t cgroup_procs
 child-checks.tsv id cgroup_procs port_free
 reap.tsv         id kind state cause sealed uploaded
 hold.tsv         id declared_mem accepted started ended
 planted.tsv      id class age_s                  class: lost-old t-upload unsealed
 gone-10s.tsv     t id class present              class: past-limit young running
 alarms-60s.tsv   first_seen_t kind subject
 void.tsv         t subject detail                subject: proc:<name> | cg:<unit> | host; absent = no void sample (soak-sample writes it for a dead or unreadable subject)
 strace-windows.txt  (not TSV; the root chain's file) per window a start line `<n> <epoch> pid=<pid>` and an end line `<n> end <epoch>`
"""
import os
import sys

T = 1_000_000.0
E = T + 7200.0
PERIOD = 5.0
A = 1_000_000_000
C = 2_000_000_000
H = 5_000_000_000
QUIET_WALL = 0.2


def write(d, name, rows):
    with open(os.path.join(d, name), "w") as f:
        for r in rows:
            f.write("\t".join(str(x) for x in r) + "\n")


def main(d, brk):
    os.makedirs(d, exist_ok=True)
    b = lambda row: brk == row
    write(d, "params.tsv", [("p2_start", T), ("p2_end", E), ("period_s", PERIOD), ("a_bytes", A), ("c_bytes", C), ("h_bytes", H),
                            ("clk_tck", 100), ("p0_syscr_per_poll", 100), ("oom_jobs", 3), ("child_expected", 6), ("dmax_expected", 5),
                            ("cancel_expected", 14), ("hold_expected", 4), ("backoff_ceiling_s", 60), ("cli_wait_interval_s", 10),
                            ("alarm_tol_s", 70), ("expected_alarm_kinds", "unuploaded,result-lost,controller-unreachable")])
    restart = T - 100.0
    outage_end = T + 4500.0
    ev = [(restart, "aged_restart", ""), (T + 3600, "agent_kill", "4242"), (T + 4440, "outage_start", ""), (outage_end, "outage_end", "")]
    write(d, "events.tsv", ev)
    with open(os.path.join(d, "strace-windows.txt"), "w") as f:
        for n, at in ((1, 300), (2, 3720), (3, 6900)):
            f.write("%d %d pid=4242\n%d end %d\n" % (n, T + at, n, T + at + 60))

    # polls: one every PERIOD + wall; walls[i] is the wall of poll i
    polls, lp, i = [], T - 300.0, 0
    while lp < E + 30:
        wall = QUIET_WALL
        if b("R1") and lp >= T:
            wall = 0.7
        if b("R3") and i % 40 == 7 and lp >= T:
            wall = 5.5
        if b("R3in") and T + 300 <= lp <= T + 360:
            wall = 5.5
        if b("R3out") and T + 400 <= lp <= T + 460:
            wall = 5.5
        if b("R3p95") and i % 10 == 3 and lp >= T:
            wall = 1.0
        if b("R1b") and restart < lp <= restart + 40:
            wall = 0.9
        if b("R19") and lp <= outage_end < lp + PERIOD + QUIET_WALL:
            wall = 200.0
        polls.append((lp + 0.1, i, lp))
        lp += PERIOD + wall
        i += 1
    write(d, "polls.tsv", polls)
    seqs = [p[0] for p in polls]

    def seq_at(t):
        n = 0
        for s in seqs:
            if s <= t:
                n += 1
            else:
                break
        return max(n - 1, 0)

    base_tickets = 100 if b("R1under6k") else 6000
    write(d, "tickets-60s.tsv", [(t, base_tickets + int((t - T) / 60)) for t in frange(T - 300, E + 1, 60)])

    # proc / cg / host every 10 s
    proc, cg, host = [], [], []
    syscr, ticks = 0, 0
    prev = seq_at(T - 300)
    for t in frange(T - 300, E + 1, 10):
        s = seq_at(t)
        rate = 120 + (80 if b("R2") and t >= E - 900 else 0) + (130 if b("R2p0") else 0)
        syscr += rate * (s - prev)
        prev = s
        ticks += 5
        late = t >= E - 1800
        rss = 300_000 + (200_000 if late and b("R4g") else 0)
        if b("R4rss") and t > T + 100:
            rss = 2_000_000
        proc.append((t, "agent", 4242, rss, rss + 1000, 40, 90, ticks, 0, syscr, 10, 5 * syscr))
        proc.append((t, "temperd", 777, 500_000, 510_000, 60, 120, 1, 1, 0, 0, 0))
        proc.append((t, "pg", 888, 200_000, 210_000, 20, 50, 1, 1, 0, 0, 0))
        oomk = 0 if t < T + 3000 else (5 if b("R6") else 3)
        agent_oom = 1 if b("R4") and t >= E - 100 else 0
        agent_max = 3 if b("R4max") and t >= E - 100 else 0
        temperd_oom = 1 if b("R5oom") and t >= E - 100 else 0
        cur = 3_000_000_000 if b("R5") and t > T + 50 else 800_000_000
        cg.append((t, "temper-agent.service", 700_000_000, 800_000_000, 0, agent_max, 0, agent_oom, 1000))
        cg.append((t, "temperd.service", cur, cur, 0, 0, 0, temperd_oom, 1000))
        cg.append((t, "temper.slice", 1_000_000_000, 1_500_000_000, 0, 0, oomk, oomk, 1000))
        sy = 40 if b("R7") else 5
        host.append((t, 20, sy, 1, 74 - sy + 5, 1.2, 30_000_000, 0.0, 0.0, 0.0))
    write(d, "proc-10s.tsv", proc)
    write(d, "cg-10s.tsv", cg)
    write(d, "host-10s.tsv", host)
    write(d, "disk-60s.tsv", [(t, 85 if b("R20") else 30, 9_000_000_000 + int(t - T) * 1000) for t in frange(T - 300, E + 1, 60)])

    # tickets
    submits, results, waits, cancels, hold, reap, child = [], [], [], [], [], [], []
    k = 0

    def sid():
        nonlocal k
        k += 1
        return "soak%08d" % k

    for n in range(60):
        a = T + 100 + n * 100
        lat = 40 if b("R8") and n < 10 else 1 + n % 4
        up = 0 if b("R9") and n == 3 else 1
        t = sid()
        submits.append((n, t, "pass", a, 0, "ticket " + t))
        results.append((t, "pass", "finished", 0, "", a + 0.5, a + 0.5 + lat, a + 0.5 + lat + 8, up))
        if n < 50:
            lag = 60 if b("R18") and n == 5 else 6
            waits.append((t, a + 0.5 + lat + 8, a + 0.5 + lat + 8 + lag))
    for n in range(14):
        t = sid()
        ct = T + 200 + n * 400 + 33
        submits.append((100 + n, t, "cancel", ct - 20, 0, "ticket " + t))
        results.append((t, "cancel", "cancelled", "", "cancelled", ct - 20, ct - 18, ct + 3, 1))
        cancels.append((t, ct, 2 if b("R10") and n == 2 else 0))
        if b("R10slow") and n == 2:
            results[-1] = (t, "cancel", "cancelled", "", "cancelled", ct - 20, ct - 18, ct + 15, 1)
    for n in range(6):
        t = sid()
        a = T + 1200 * (n + 1) + 7
        submits.append((200 + n, t, "child", a, 0, "ticket " + t))
        results.append((t, "child", "finished", 0, "", a, a + 2, a + 20, 1))
        child.append((t, 2 if b("R13procs") and n == 4 else 0, 0 if b("R13") and n == 4 else 1))
    for n in range(3):
        t = sid()
        a = T + 3000 + n
        submits.append((300 + n, t, "oom", a, 0, "ticket " + t))
        results.append((t, "oom", "finished", 137, "oom", a, a + 2, a + 9, 1))
    for n in range(5):
        submits.append((400 + n, "-", "dmax", T + 1800 + n, 0 if b("R16") and n == 1 else 30, "refused: deadline above D_max"))
    t = sid()
    submits.append((500, t, "abandoned", T + 3500, 0, "ticket " + t))
    results.append((t, "abandoned", "abandoned", "", "signal", T + 3500, T + 3502, T + 3700, 1))
    reap.append((t, "abandoned_mvn", "abandoned", "signal", 1, 1))
    for n in range(3):
        t = sid()
        a = T + 3590 + n
        submits.append((510 + n, t, "pass", a, 0, "ticket " + t))
        results.append((t, "pass", "finished", 0, "", a, a + 1, a + 61, 1))
        reap.append((t, "running_at_kill", "finished", "", 0 if b("R11") and n == 1 else 1, 1))
    for n in range(4):
        t = sid()
        a = T + 4200
        s = a + (1 if b("R12") else (1 if n < 2 else 16))
        run = 10
        if b("R12held"):
            s, run = a + 1 + 0.5 * n, 0.3
        if b("R12peak"):
            s = a + (1 if n < 3 else 16)
        submits.append((600 + n, t, "pass", a, 0, "ticket " + t))
        results.append((t, "pass", "finished", 0, "", a, s, s + run, 1))
        hold.append((t, 2_000_000_000, a, s, s + run))
    if b("R19lost"):
        t = sid()
        submits.append((700, t, "pass", T + 4450, 0, "ticket " + t))
        results.append((t, "pass", "finished", 0, "", T + 4450, T + 4451, T + 4470, 0))
    write(d, "submits.tsv", submits)
    write(d, "results.tsv", results)
    write(d, "waits.tsv", waits)
    write(d, "cancels.tsv", cancels)
    write(d, "child-checks.tsv", child)
    write(d, "reap.tsv", reap)
    write(d, "hold.tsv", hold)

    # planted + gone + alarms
    planted, gone, alarms = [], [], []
    lost = ["lostold%05d" % n for n in range(30)]
    tup = ["tupload%05d" % n for n in range(30)]
    uns = ["unseal%06d" % n for n in range(60)]
    for x in lost:
        planted.append((x, "lost-old", 7.5 * 86400))
    for x in tup:
        planted.append((x, "t-upload", 1800))
    for x in uns:
        planted.append((x, "unsealed", 3 * 86400))
    write(d, "planted.tsv", planted)
    old = ["settled%05d" % n for n in range(60)] + lost + uns
    young = ["young%07d" % n for n in range(20)] + tup
    for t in frange(T - 20, E + 1, 10):
        for n, x in enumerate(old):
            gone_at = T + 600 if not (b("R14b") and n == 0) else E + 100
            gone.append((t, x, "past-limit", 0 if t >= gone_at else 1))
        for n, x in enumerate(young):
            bad = b("R14") and n == 3 and t >= T + 2000
            gone.append((t, x, "young", 0 if bad else 1))
        gone.append((t, "running0001", "running", 1))
    write(d, "gone-10s.tsv", gone)
    for n, x in enumerate(tup):
        alarms.append((T + 1800 + 5 * (n % 3) + (300 if b("R15late") and n == 5 else 0), "unuploaded", x))
    for x in (lost[:-1] if b("R15subset") else lost):
        alarms.append((T + 60, "result-lost", x))
    if b("R15"):
        alarms.append((T + 60, "result-lost", tup[0]))
    alarms.append((T + 4500 + 20, "controller-unreachable", "agent"))
    if b("R17"):
        alarms.append((T + 5000, "disk-weird", "host"))
    write(d, "alarms-60s.tsv", sorted(alarms))
    voids = {"R4void": [(T + 100, "cg:temper-agent.service", "temper-agent.service")],
             "R5void": [(T + 100, "cg:temperd.service", "temperd.service")],
             "R6void": [(T + 100, "cg:temper.slice", "temper.slice")],
             "R2void": [(T + 100, "proc:agent", "4242")],
             "R4voidproc": [(T + 2000, "proc:agent", "4242")],
             "VOIDkill": [(T + 3610 + 10 * k, "proc:agent", "4242") for k in range(3)],
             "VOIDpastkill": [(T + 3600 + 60 + 10, "proc:agent", "4242")]}
    if brk in voids:
        write(d, "void.tsv", voids[brk])


def frange(a, b, step):
    t = a
    while t < b:
        yield t
        t += step


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "")
