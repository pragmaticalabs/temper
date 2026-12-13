#!/bin/sh
# the fake ci/terra-build.sh <pin file> <output dir>: logs who and with what, then writes the repository's marker files (switches in state/: terra-fail, terra-wrongpin, terra-hardlink)
R=${HOME%%/var/lib/temper-update/*}; ST=$(dirname "$R")/state
echo "terra-build argv: $* repo=$TERRA_REPO ref=$TERRA_REF" >> "$ST/terra.log"
env | sort | sed 's/^/terra env: /' >> "$ST/terra.log"; echo "terra gitconfig path: ${GIT_CONFIG_GLOBAL:-unset}" >> "$ST/terra.log"; G=${GIT_CONFIG_GLOBAL:-/nonexistent}
if [ -f "$G" ]; then { echo "terra gitconfig mode: $(ls -l "$G" | cut -c1-10)"; [ -O "$G" ] && echo "terra gitconfig owner: writer"; } >> "$ST/terra.log"; sed 's/^/terra gitconfig: /' "$G" >> "$ST/terra.log"; else echo "terra gitconfig: absent" >> "$ST/terra.log"; fi
echo "terra uid: $(cat "$ST/unit-uid")" >> "$ST/terra.log"
[ -f "$ST/terra-fail" ] && { echo "terra failure" >&2; exit 1; }
pin=$(head -n 1 "$1"); out=$2
mkdir -p "$out/org/x"; echo jar > "$out/org/x/a.jar"; echo "h  org/x/a.jar" > "$out/SHA256SUMS"
if [ -f "$ST/terra-wrongpin" ]; then echo 0000 > "$out/SOURCE-SHA"; else echo "$pin" > "$out/SOURCE-SHA"; fi
[ -f "$ST/terra-hardlink" ] && ln "$out/org/x/a.jar" "$ST/hardlinked-terra"
exit 0
