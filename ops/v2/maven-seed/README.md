# The Maven seed of a build host

A job starts with an empty local repository. Without a seed it loads 450 to 1200 files from Maven Central before its first class is compiled, and a refusal by Central (429)
ends it as `deps-unresolved`. With the seed it copies them from the host's own disk; what the seed lacks still comes from Central.

## What is on the host
All of it belongs to `temper`, nothing needs root:

| path | what |
|---|---|
| `/home/temper/.m2/seed-<date>` | the files, each with its `.sha1`, read-only |
| `/home/temper/.m2/seed` | link to the seed in use |
| `/home/temper/.m2/settings.xml` | `settings.xml` of this directory: every build asks `file:///home/temper/.m2/seed` first, releases only, a wrong checksum fails |

Read-only here is protection against a mistake, not against a job: jobs run as the same user.

This directory stands outside `ops/v2/provision` on purpose: what runs there runs as root and writes only through `root-io`; `make.py` is run as `temper`, never as root.

## What may be in it
- Every release that a green build downloaded from Central, checked against Central's checksum.
- Of `org/pragmatica*` only the versions in `own-published.txt`. Its rule is at the top of the file: published, by name and version, never a SNAPSHOT, never a version that a tree
  we build carries itself. Otherwise a job could take a published module where the tree's own is missing.

## Make it
Source: the local repositories of green full builds of the current base (`/home/temper/.temper/ws/<ticket>/.m2-local`, there for about 90 minutes after the job).

1. Read the version in the root pom of each tree we build.
2. `python3 -I make.py <new empty directory> own-published.txt <version,version> <.m2-local> ...`. It ends with 1 when a checksum differs, a file is not allowed or a listed one is
   absent; then the seed is not used. A listed version that a tree carries is refused before anything is copied.
3. Pack it (`tar -czf seed-<date>.tgz -C <directory> .`) and note the checksum. The same file goes to every host.

## Put it on a host
Running jobs are not disturbed, so the host need not be drained. As `temper`, one host after the other:

1. Unpack into `/home/temper/.m2/seed-<date>` and compare every file with its `.sha1`. Unpack once: several copies in a row fill the page cache and can raise `reserve-low`.
2. `chmod -R a-w` on the directory, then switch the link: `ln -sfn seed-<date> seed.new && mv -T seed.new seed`.
3. `settings.xml` last (copy beside it, `chmod 444`, `mv`), and only when the seed is complete.
4. Proof: one job that started afterwards. Maven notes the origin of each file:

       find /home/temper/.temper/ws/<ticket>/.m2-local -name _remote.repositories | xargs grep -h '>' | sed 's/.*>\(.*\)=/\1/' | sort | uniq -c

   All of them say `host-seed`, none `central`.

## Take it away
Delete `settings.xml`. The next job loads from Central as before.

## When to make a new one
When a green full build still loads more than a handful of files from Central: a dependency has changed. Nothing reports that yet; look with the command above after a change of
dependencies. An older seed is never wrong, only incomplete, since a release does not change.
