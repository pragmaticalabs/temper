#!/usr/bin/env python3
"""identity-check.py: the `identity` key's predicate (design §13.2.3; r13g, restated by r13i and r13j). Reads identity-read.sh's
raw lines on stdin.
Usage: identity-check.py <user uid> <dispositions file>   (a disposition line: `container <name> kept <reason>`)

INVARIANT (review-tv2-r13h F7/F8, adopted): every class is read from its authority and prints its scope; v1_closed
holds iff exactly five `closed` lines print and no RED, where RED includes any `unreadable` line, a missing scope line,
a zero scope and a missing control. A reader that died early, a /proc that cannot be read, or a manager whose paths
cannot be listed can never read as closed.
  closed account    shell nologin|false, password locked (L), account expired (an expire day <= today), and no sudo
                    runas list of any account, root included, that reaches the user (`sudoer runas` lines; C-L2: an
                    (ALL) list is one of them and is never waived)
  closed spools     no key file sshd reads, no AuthorizedKeysCommand, no linger file, no crontab spool, no cron table
                    line with the user's name in its user column, no root-run cron table naming the home, no at job
  closed units      no unit file on the manager's paths runs as the user, names the home, or runs a program the user
                    owns; no loaded unit runs as the user; no setid file owned by the user on any mount that honours it
  closed processes  no pid with the user's uid as real, effective, saved or fs uid, with the read's scope > 0, its own pid
                    and pid 1 seen, read in the init pid namespace (C-L3: pidns=4026531836)
  closed containers every container of root's dockerd that is running or has a restart policy carries a `kept`
                    disposition, and none runs as the user's uid
Scope rule (r13j, check-tv2-r13i N7; ONE table): every kind in SCOPED is a class, not a single fact, and its scope line
must be present with each listed count >= 1 (absent= is the authority itself missing: `sudo absent`, `at queue=absent`,
`container daemon=none`); the single facts (account, linger, marker) need none. Extra proc controls: unreadable = 0,
self=yes, pid1=yes, pidns = the init pid namespace. A manager that runs must list its loaded units (loaded >= 1).
"""
import sys, time
uid, disp_file = sys.argv[1], sys.argv[2]
kept = {l.split()[1] for l in open(disp_file, encoding='utf-8') if l.startswith('container ') and len(l.split()) >= 3 and l.split()[2] == 'kept'}
red, seen, procs, scopes = [], set(), 0, {}
today = int(time.time() // 86400)
KINDS = {'account', 'sudoer', 'keys', 'linger', 'cron', 'at', 'unit', 'setid', 'proc', 'container', 'marker', 'starter',
         'scope', 'unreadable', 'host'}
for line in sys.stdin:
    f = line.split()
    if not f:
        continue
    k = f[0]
    if k not in KINDS:
        red.append(f'RED unknown line: {line.strip()[:100]}'); continue
    seen.add(k)
    kv = dict(x.split('=', 1) for x in f[1:] if '=' in x)
    if k in ('starter', 'host'):
        continue
    if k == 'unreadable':
        red.append(f'RED unreadable {" ".join(f[1:])}')
    elif k == 'scope' and len(f) >= 2:
        scopes[f[1]] = kv if f[2:] != ['absent'] else {'absent': 'yes'}
    elif k == 'account':
        if not kv.get('shell', '').rsplit('/', 1)[-1] in ('nologin', 'false'):
            red.append(f"RED account shell {kv.get('shell')}")
        if kv.get('pw') != 'L':
            red.append(f"RED account password {kv.get('pw')} (not locked)")
        e = kv.get('expire', '')
        if not e.isdigit() or int(e) > today:
            red.append(f"RED account expire '{e}' (not expired)")
    elif k == 'sudoer':
        red.append(f'RED sudoer {" ".join(f[1:])}')
    elif k == 'keys':
        red.append(f'RED keys {" ".join(f[1:])}')
    elif k == 'linger' and f[1:] != ['absent']:
        red.append(f'RED linger {" ".join(f[1:])}')
    elif k == 'cron' and f[1:] != ['absent']:
        red.append(f'RED cron {" ".join(f[1:])}')
    elif k == 'at' and f[1:] != ['0']:
        red.append(f'RED at jobs {" ".join(f[1:])}')
    elif k == 'unit':
        red.append(f'RED unit {" ".join(f[1:])}')
    elif k == 'setid':
        red.append(f'RED setid {" ".join(f[1:])}')
    elif k == 'proc':
        procs += 1
    elif k == 'container' and f[1:] != ['none-daemon']:
        name = f[1]
        user = kv.get('user', '').split(':')[0]
        live = kv.get('state') == 'running' or kv.get('restart', 'no') not in ('no', '')
        if user == uid and kv.get('state') == 'running':
            red.append(f'RED container {name} runs as uid {uid}')
        elif live and name not in kept:
            red.append(f"RED container {name} restart={kv.get('restart')} state={kv.get('state')}: no kept disposition")
    elif k == 'marker' and f[1:] != ['present']:
        red.append('RED marker absent')
if procs:
    red.append(f'RED processes with uid {uid}: {procs}')

def num(c, key):
    v = scopes.get(c, {}).get(key, '')
    return int(v) if v.isdigit() else -1
INIT_PIDNS = '4026531836'   # PROC_PID_INIT_INO: the init pid namespace; a reader in any other one may not see every pid
# kind -> (its scope class, the counts that must be >= 1, the values that say the authority is absent)
SCOPED = {'sudoer': ('sudo', (), ('absent',)), 'keys': ('keys', ('files',), ()), 'cron': ('cron', ('tables',), ()),
          'at': ('at', (), ('queue=absent',)), 'unit': ('units', ('paths', 'files'), ()),
          'setid': ('setid', ('mounts',), ()), 'proc': ('proc', ('read',), ()),
          'container': ('container', ('listed',), ('daemon=none',))}
for kind, (c, counts, absent) in sorted(SCOPED.items()):
    if c not in scopes:
        red.append(f'RED unread scope {c} (the {kind} class prints no scope line)')
        continue
    raw = ' '.join(f'{k}={v}' for k, v in scopes[c].items())
    if any(a in raw or scopes[c].get(a) == 'yes' for a in absent):
        continue
    for k in counts:
        if num(c, k) < 1:
            red.append(f'RED scope {c} {k}={scopes[c].get(k)}')
if 'units' in scopes and scopes['units'].get('manager') == 'yes' and num('units', 'loaded') < 1:
    red.append(f"RED scope units manager=yes loaded={scopes['units'].get('loaded')}")
if 'proc' in scopes:
    p = scopes['proc']
    if num('proc', 'unreadable') != 0 or p.get('self') != 'yes' or p.get('pid1') != 'yes' or p.get('pidns') != INIT_PIDNS:
        red.append(f"RED scope proc read={p.get('read')} unreadable={p.get('unreadable')} self={p.get('self')} pid1={p.get('pid1')} pidns={p.get('pidns')}")
for k in sorted({'account', 'linger', 'cron', 'at', 'container', 'marker'} - seen):
    red.append(f'RED unread {k}')
for r in red:
    print(r)
if not red:
    for c in ('account', 'spools', 'units', 'processes', 'containers'):
        print(f'closed {c}')
sys.exit(1 if red else 0)
