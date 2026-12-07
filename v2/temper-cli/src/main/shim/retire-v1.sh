#!/bin/sh
# N1: retire the v1 CLI on the Mac. ~/.local/bin/temper and ~/.local/lib/temper/ MOVE (never deleted) to
# ~/.local/lib/temper-v1-retired/{bin/temper,lib/}, kept for rollback and off the PATH. Idempotent: a part already moved is skipped.
# It never moves the v2 link, and it refuses (exit 31) before moving anything when the retired dir already holds a name it would
# fill, so no earlier retirement is overwritten. Usage: retire-v1.sh
set -eu
if [ "$#" -ne 0 ]; then
    echo "usage: retire-v1.sh" >&2
    exit 30
fi
shim="$HOME/.local/bin/temper"
lib="$HOME/.local/lib/temper"
retired="$HOME/.local/lib/temper-v1-retired"
v2_shim="$HOME/.temper/cli/bin/temper"

move_shim=no
move_lib=no
# the v2 link at the shim's name is not v1's
if [ -e "$shim" ] || [ -L "$shim" ]; then
    if [ ! -L "$shim" ] || [ "$(readlink "$shim")" != "$v2_shim" ]; then
        move_shim=yes
    fi
fi
if [ -e "$lib" ] || [ -L "$lib" ]; then
    move_lib=yes
fi
if [ "$move_shim" = yes ] && { [ -e "$retired/bin/temper" ] || [ -L "$retired/bin/temper" ]; }; then
    echo "retire-v1: $retired/bin/temper already exists; nothing moved" >&2
    exit 31
fi
if [ "$move_lib" = yes ] && { [ -e "$retired/lib" ] || [ -L "$retired/lib" ]; }; then
    echo "retire-v1: $retired/lib already exists; nothing moved" >&2
    exit 31
fi
if [ "$move_shim" = yes ]; then
    mkdir -p "$retired/bin"
    mv "$shim" "$retired/bin/temper"
    echo "retire-v1: moved $shim -> $retired/bin/temper"
fi
if [ "$move_lib" = yes ]; then
    mkdir -p "$retired"
    mv "$lib" "$retired/lib"
    echo "retire-v1: moved $lib -> $retired/lib"
fi
if [ "$move_shim" = no ] && [ "$move_lib" = no ]; then
    echo "retire-v1: nothing to retire"
fi
