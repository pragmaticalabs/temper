#!/bin/sh
# Test install: temper-cli.jar and the shim go to ~/.temper/cli/{lib,bin} and nowhere else. It never creates ~/.local/bin or
# links `temper` there, so a v1 `temper` on the PATH stays what it was. Usage: install-test.sh <temper-cli.jar>
set -eu
if [ "$#" -ne 1 ]; then
    echo "usage: install-test.sh <temper-cli.jar>" >&2
    exit 30
fi
here=$(cd "$(dirname "$0")" && pwd)
dest="$HOME/.temper/cli"
mkdir -p "$dest/bin" "$dest/lib"
cp "$here/temper" "$dest/bin/temper"
chmod 755 "$dest/bin/temper"
cp "$1" "$dest/lib/temper-cli.jar"
