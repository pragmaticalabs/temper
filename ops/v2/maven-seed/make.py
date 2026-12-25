# usage: python3 -I make.py DEST OWN_LIST TREE_VERSIONS SRC_M2...
# Fills a seed (a file repository in Maven's layout) from job repositories: only files Maven recorded as downloaded from Central, each checked against Central's .sha1 kept beside it.
# Of org/pragmatica* only the exact versions in OWN_LIST. TREE_VERSIONS: comma-separated versions that the trees we build carry themselves; a listed version among them is refused.
import sys, os, hashlib, shutil
dest, listed, trees, srcs = sys.argv[1], sys.argv[2], set(sys.argv[3].split(',')), sys.argv[4:]
own = [l.split() for l in open(listed) if l.strip() and not l.startswith('#')]
for g, a, v in own:
    if 'SNAPSHOT' in v or v in trees or not v[0].isdigit() or not g.startswith('org/pragmatica'):
        sys.exit('REFUSED: %s %s %s is no version the seed may hold' % (g, a, v))
allowed = {'/'.join(x) for x in own}
def ours(rel): return rel.startswith('org/pragmatica')
n = size = bad = nosum = passed = 0
for src in srcs:
    for d, dirs, files in os.walk(src):
        rel = os.path.relpath(d, src)
        if '_remote.repositories' not in files: continue
        if ours(rel) and rel not in allowed: passed += 1; continue
        if rel.endswith('-SNAPSHOT'): continue
        for line in open(os.path.join(d, '_remote.repositories'), errors='replace'):
            if '>central=' not in line: continue
            f = line.split('>')[0]
            if '/' in f or f not in files: continue
            to = os.path.join(dest, rel, f)
            if os.path.exists(to): continue
            data = open(os.path.join(d, f), 'rb').read()
            sums = os.path.join(d, f + '.sha1')
            if not os.path.exists(sums): nosum += 1; continue
            text = open(sums).read().split()
            if not text or text[0].lower() != hashlib.sha1(data).hexdigest(): bad += 1; print('BAD', rel, f); continue
            os.makedirs(os.path.dirname(to), exist_ok=True)
            open(to + '.tmp', 'wb').write(data); os.rename(to + '.tmp', to)
            shutil.copyfile(sums, to + '.sha1')
            n += 1; size += len(data)
held = {os.path.relpath(d, dest) for d, _, fs in os.walk(dest) if fs}
wrong = [r for r in held if ours(r) and r not in allowed]
absent = sorted(allowed - held)
print('files', n, 'MiB', size >> 20, 'bad', bad, 'without sum', nosum, 'own directories passed over', passed)
print('own in the seed', len([r for r in held if ours(r)]), 'not allowed', wrong, 'listed but absent', absent)
sys.exit(1 if wrong or bad or absent else 0)
