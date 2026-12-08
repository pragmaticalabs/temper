#!/bin/sh
# N3: link ~/.local/bin/temper -> ~/.temper/cli/bin/temper. The shim and jar come from install-test.sh (N2); this only adds the link.
# Refuses while v1's ~/.local/lib/temper/temper-cli.jar exists (32; run retire-v1.sh first), and that is the first check. Also refuses
# when the v2 install is missing (33) or when another file already holds the link's name (34). After linking, and also when the link
# already exists, `command -v temper` under the caller's PATH must resolve to the link; if an earlier PATH entry holds a `temper`
# (or ~/.local/bin is not on PATH) it refuses with 35 and names that entry. The refusal keeps the link: it is correct, and a rerun
# after the PATH is fixed exits 0 without any cleanup. Idempotent. Usage: install-path.sh
set -eu
v1_jar="$HOME/.local/lib/temper/temper-cli.jar"
shim="$HOME/.temper/cli/bin/temper"
jar="$HOME/.temper/cli/lib/temper-cli.jar"
link="$HOME/.local/bin/temper"

if [ -e "$v1_jar" ] || [ -L "$v1_jar" ]; then
    echo "install-path: v1's $v1_jar exists; run retire-v1.sh first" >&2
    exit 32
fi
if [ "$#" -ne 0 ]; then
    echo "usage: install-path.sh" >&2
    exit 30
fi
if [ ! -x "$shim" ] || [ ! -r "$jar" ]; then
    echo "install-path: no v2 install under $HOME/.temper/cli; run install-test.sh <temper-cli.jar> first" >&2
    exit 33
fi
# The caller's PATH must resolve `temper` to the link. -ef accepts a PATH entry written with a trailing slash or as a symlink to the dir.
check_path() {
    found=$(command -v temper 2>/dev/null || true)
    if [ -z "$found" ]; then
        echo "install-path: temper is not on PATH; put $HOME/.local/bin on PATH (the link at $link is in place)" >&2
        exit 35
    fi
    if [ "$found" != "$link" ] && ! [ "$found" -ef "$link" ]; then
        echo "install-path: $(dirname "$found") on PATH shadows $link (it resolves temper to $found); move $HOME/.local/bin ahead of it (the link is in place)" >&2
        exit 35
    fi
}

if [ -L "$link" ] && [ "$(readlink "$link")" = "$shim" ]; then
    echo "install-path: $link already links $shim"
    check_path
    exit 0
fi
if [ -e "$link" ] || [ -L "$link" ]; then
    echo "install-path: $link already exists and is not the v2 link; retire-v1.sh moves a v1 shim" >&2
    exit 34
fi
mkdir -p "$HOME/.local/bin"
ln -s "$shim" "$link"
echo "install-path: linked $link -> $shim"
check_path
