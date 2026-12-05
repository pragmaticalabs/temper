#!/bin/sh
# check-pragmatica-jars.sh <dependency:list file with absolute filenames> <maven.repo.local.tail value> <output pragmatica-jars.sha256>
# The frozen directory is the FIRST entry of the tail (design 5.5 a: listed first, ahead of the seed).
# Design v2 section 5.5 (a): the build fails unless every org.pragmatica-lite* jar the module resolved has, in the frozen
# SHA256SUMS, a line with the same hash AND the same repository-relative path. Fail closed: no list, no sums, or no
# pragmatica jar at all is a failure, so a build that resolved nothing cannot pass. Writes the checked lines to the output.
set -eu
list=$1; sums=${2%%,*}/SHA256SUMS; out=$3
[ -s "$list" ] || { echo "check-pragmatica-jars: no dependency list $list" >&2; exit 1; }
[ -s "$sums" ] || { echo "check-pragmatica-jars: no frozen SHA256SUMS at $sums (is maven.repo.local.tail set?)" >&2; exit 1; }
mkdir -p "$(dirname "$out")"; : > "$out.tmp"
n=0; bad=0
for entry in $(grep -E '^ *org\.pragmatica-lite[.:]' "$list" | sed 's/ -- .*//' | tr -d ' ' | LC_ALL=C sort); do
  path=${entry##*:}
  case $path in */org/pragmatica-lite/*) ;; *) echo "check-pragmatica-jars: path outside a repository: $path" >&2; bad=$((bad + 1)); continue ;; esac
  rel=org/pragmatica-lite/${path#*/org/pragmatica-lite/}
  hash=$(sha256sum "$path" | cut -d' ' -f1)
  if grep -qxF "$hash  $rel" "$sums"; then
    printf '%s  %s\n' "$hash" "$rel" >> "$out.tmp"; n=$((n + 1)); echo "check-pragmatica-jars: ok $rel <- $path"
  else
    echo "check-pragmatica-jars: NOT FROZEN: $rel (sha256 $hash, resolved from $path)" >&2; bad=$((bad + 1))
  fi
done
[ "$bad" -eq 0 ] || { echo "check-pragmatica-jars: $bad pragmatica jar(s) differ from the frozen repository" >&2; rm -f "$out.tmp"; exit 1; }
[ "$n" -gt 0 ] || { echo "check-pragmatica-jars: the module resolved no pragmatica jar" >&2; rm -f "$out.tmp"; exit 1; }
mv "$out.tmp" "$out"; echo "check-pragmatica-jars: $n pragmatica jar(s) equal the frozen SHA256SUMS"
