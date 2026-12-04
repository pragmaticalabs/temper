#!/usr/bin/env python3
"""close-precondition.py: the per-host precondition of the identity close (design §13.2.2; r13h, revised by r13i, r13j).

Usage: close-precondition.py <table> <host> --host-read F --census F --tickets F --registry F --mac-read F
                             [--alarms F] [--user aether]
  <table>      rows/close-precondition.rows
  --host-read  identity-read.sh <user>'s output on h (its `host`, `starter`, `sudoer` and `scope sudo` lines are read here)
  --census     the move transcript's disposition lines: `consumer <h> <name> <disposition> <act> by=<who>`
  --tickets    `temper queue --since <first admission UTC> --json`, one JSON object per line, fields host, kind, lane,
               source, verdict, state [unverified: the field names; S1's `--json` fixes them and this script's fixture
               pins them]
  --registry   the Mac's `~/.config/bb-temper/hosts`
  --mac-read   `v1-close-route.sh mac <h>`'s output (`mac <source> ...` hits and `macscope <source> ...` lines)
  --alarms     one `temper alarms --json` answer from v2's controller [unverified: its fields; S1 fixes them]

INVARIANT: h's precondition is green iff every row of h in the table reads green AND every `starter` line of h is
covered by a row of h AND every Mac source with a hit has a row of h. Each failure prints `open: consumer <name> not
migrated (<why>)`. Before the last line it prints `input starters-sha256=<sha256 of the sorted unique starter lines>
at=<epoch>`, which the close compares with its own fresh read and its clock (F4). The last line is `precondition <h>
green` or `precondition <h> open <n>`. Exit 0 green, 3 open, 2 usage.
Fail closed: an unreadable evidence file, a table with no row for h, an unknown read form, a row of the wrong width, a
host read taken on another host (its `host` line), or a source read with no scope is an `open:` line, never a skip.
The lockout is NOT a row: it is v1-close-route.sh's host-observed proof (C-L1, §13.2.2).
Read form `reader sudo-runas` (C-L2, round2-inputs.md:119): green iff the host read has its `scope sudo` line and no
`sudoer runas` line; an (ALL) runas list that reaches the user is one such line, and no option of this script waives it.
"""
import hashlib, json, sys, time

def usage():
    print('usage: close-precondition.py <table> <host> --host-read F --census F --tickets F --registry F --mac-read F [--alarms F] [--user U]', file=sys.stderr)
    sys.exit(2)

a = sys.argv[1:]
if len(a) < 2:
    usage()
table, host, opts = a[0], a[1], {}
i = 2
while i < len(a):
    if not a[i].startswith('--') or i + 1 >= len(a):
        usage()
    opts[a[i][2:]] = a[i + 1]; i += 2
user = opts.get('user', 'aether')
opens, greens = [], []

def openl(name, why):
    opens.append(f'open: consumer {name} not migrated ({why})')

def lines_of(key):
    p = opts.get(key)
    if not p:
        return None
    try:
        return open(p, encoding='utf-8').read().split('\n')
    except OSError as e:
        return None

rows = []
try:
    for n, l in enumerate(open(table, encoding='utf-8').read().split('\n'), 1):
        if not l.strip() or l.startswith('#'):
            continue
        f = [x.strip() for x in l.split(' | ')]
        if len(f) != 6:
            openl(f'table-line-{n}', f'{len(f)} columns, not 6'); continue
        if f[0] == host:
            rows.append(f)
except OSError:
    openl('table', f'unreadable {table}')
if not rows:
    openl('table', f'no row for {host}')

hr, cen, tix, reg, mac, alm = (lines_of(k) for k in ('host-read', 'census', 'tickets', 'registry', 'mac-read', 'alarms'))
starters, read_host = [], None
if hr is None:
    openl('host-read', 'unreadable or not given')
else:
    for l in hr:
        f = l.split()
        if not f:
            continue
        if f[0] == 'starter' and len(f) >= 3:
            starters.append(f'{f[1]}:{f[2]}')
        elif f[0] == 'host' and len(f) == 2:
            read_host = f[1]
    if read_host != host:
        openl('host-read', f'the read was taken on {read_host}, not {host} (no `host {host}` line)')
starter_lines = sorted({l for l in (hr or []) if l.startswith('starter ')})
digest = hashlib.sha256(''.join(x + '\n' for x in starter_lines).encode()).hexdigest()

records = []
if tix is not None:
    for n, l in enumerate(tix, 1):
        if l.strip():
            try:
                records.append(json.loads(l))
            except ValueError:
                openl('tickets', f'line {n} is not JSON')

def read_ticket(name, spec):
    if tix is None:
        return 'tickets unreadable or not given'
    w = spec.split()
    if 'on' not in w:
        return f'bad ticket read: {spec}'
    k = w.index('on')
    kind, cond, hosts = w[0], dict(x.split('=', 1) for x in w[1:k] if '=' in x), w[k + 1].split(',') if k + 1 < len(w) else []
    if host in hosts:
        return f'a ticket on {host} itself cannot pass before its close (P17)'
    for r in records:
        if r.get('kind') == kind and r.get('verdict') == 'PASSED' and r.get('state') == 'INGESTED' and r.get('host') in hosts \
                and all(r.get(c) == v for c, v in cond.items()):
            return None
    return f'no INGESTED PASSED {spec}'

def read_census(name, retires, spec):
    if cen is None:
        return 'census unreadable or not given'
    w = spec.split()
    disp, by = w[0], (w[1].split('=', 1)[1] if len(w) > 1 and w[1].startswith('by=') else None)
    act = retires.split(':', 1)[1] if retires.startswith('retired:') else '-'
    want = f'consumer {host} {name} {disp} {act} by={by}'
    if want in (l.strip() for l in cen):
        return None
    return f'no census line `{want}`'

def read_registry():
    # F5: green iff the file is the registry (its `key` line: the positive control) and has no `host <h>` line
    if reg is None:
        return 'registry unreadable or not given'
    if not any(l.split()[:1] == ['key'] for l in reg):
        return 'the file has no `key` line: not the registry (positive control)'
    if any(l.split()[:2] == ['host', host] for l in reg):
        return f'the registry still lists {host}'
    return None

macsrc = {}
if mac is not None:
    for l in mac:
        f = l.split()
        if len(f) >= 2 and f[0] == 'macscope':
            macsrc.setdefault(f[1], []).insert(0, 'scope ' + ' '.join(f[2:]))
        elif len(f) >= 3 and f[0] == 'mac':
            macsrc.setdefault(f[1], []).append(' '.join(f[2:]))
        elif f and f[0] == 'unreadable':
            macsrc.setdefault('routes', []).append('unreadable ' + ' '.join(f[1:]))

def read_mac(src):
    # F9: one row per Mac consumer; open on any hit that reaches `aether` on h, or on a source read with no scope
    if mac is None:
        return 'mac read unreadable or not given'
    got = macsrc.get(src, [])
    sc = [x for x in got if x.startswith('scope ')]
    if not sc or 'unreadable' in sc[0] or sc[0].split('=')[-1] in ('0', ''):
        return f'the {src} read has no scope (unread): {sc[0] if sc else "no macscope line"}'
    hits = [x for x in got if not x.startswith('scope ')]
    return f'{len(hits)} hit(s) reach aether on {host}: {hits[0][:120]}' if hits else None

def read_reader(what):
    # C-L2: a sudo runas list of any account (root included) that reaches the user is red, never waived
    if what != 'sudo-runas':
        return f'unknown reader read: {what}'
    if hr is None:
        return 'host read unreadable or not given'
    if not any(l.split()[:2] == ['scope', 'sudo'] for l in hr):
        return 'the host read has no `scope sudo` line (sudo unread)'
    g = [l.strip() for l in hr if l.split()[:2] == ['sudoer', 'runas']]
    return f'{len(g)} sudo runas list(s) reach the user (C-L2, never waived): {g[0][:120]}' if g else None

def read_alarms():
    # F10: one `temper alarms --json` answer, not a build ticket
    if alm is None:
        return 'no `temper alarms --json` answer given'
    try:
        o = json.loads('\n'.join(alm))
    except ValueError:
        return 'the alarms answer is not JSON'
    if not isinstance(o, dict) or not isinstance(o.get('alarms'), list):
        return 'the alarms answer has no `alarms` list'
    return None

for _, name, covers, _, retires, read in rows:
    w = read.split()
    form = w[0] if w else ''
    if form == 'ticket':
        why = read_ticket(name, ' '.join(w[1:]))
    elif form == 'census':
        why = read_census(name, retires, ' '.join(w[1:])) if len(w) > 1 else 'census read without a disposition'
    elif form == 'registry-absent':
        why = read_registry()
    elif form == 'mac' and len(w) == 2:
        why = read_mac(w[1])
    elif form == 'reader' and len(w) == 2:
        why = read_reader(w[1])
    elif form == 'answer' and w[1:] == ['alarms']:
        why = read_alarms()
    else:
        why = f'unknown read form: {read}'
    if why:
        openl(name, why)
    else:
        greens.append(f'green {name} ({read})')

covered = {c for r in rows for c in r[2].split(',') if c != '-'}
for s in sorted(set(starters)):
    if s not in covered:
        openl(s, 'no row: a starter of the closing user that the table does not name')

rowsrc = {r[5].split()[1] for r in rows if r[5].split()[:1] == ['mac'] and len(r[5].split()) == 2}
if any(r[5] == 'registry-absent' for r in rows):
    rowsrc.add('registry')   # the registry row reads the same file: a `host <h>` line is its hit (one way, F5)
for src, got in sorted(macsrc.items()):
    if src not in rowsrc and (src == 'routes' or any(not x.startswith('scope ') for x in got)):
        openl(f'mac-{src}', f'a Mac source with hits and no row: {got[-1][:120]}')

for g in greens:
    print(g)
for o in opens:
    print(o)
print(f'input starters-sha256={digest} at={int(time.time())} host={host}')
print(f'precondition {host} green' if not opens else f'precondition {host} open {len(opens)}')
sys.exit(3 if opens else 0)
