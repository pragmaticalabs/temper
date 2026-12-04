#!/bin/sh
# STUB (red commit): installs under ~/.temper/cli and also links ~/.local/bin/temper.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
dest="$HOME/.temper/cli"
mkdir -p "$dest/bin" "$dest/lib" "$HOME/.local/bin"
cp "$here/temper" "$dest/bin/temper"
chmod 755 "$dest/bin/temper"
cp "$1" "$dest/lib/temper-cli.jar"
ln -sf "$dest/bin/temper" "$HOME/.local/bin/temper"
