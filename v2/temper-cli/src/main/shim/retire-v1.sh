#!/bin/sh
# N1: retire the v1 CLI on the Mac. ~/.local/bin/temper and ~/.local/lib/temper/ MOVE (never deleted) to
# ~/.local/lib/temper-v1-retired/{bin/temper,lib/}, kept for rollback and off the PATH. Idempotent: a part already moved is skipped.
# It never moves the v2 link, and it refuses (exit 31) before moving anything when the retired dir already holds a name it would
# fill, so no earlier retirement is overwritten. Usage: retire-v1.sh
#
# MOVES record (C-ROLLBACK-CLI): $retired/MOVES lists every move retire-v1 made, one per line, in move order (shim, then lib):
#   <original absolute path> TAB <retired absolute path> LF
# The rollback consumes it as the exact inverse: it moves each retired path back to its original path, so the v1 CLI runs with the
# pre-cutover environment unchanged. The record is written atomically (tmp + mv) after each move succeeded, and it is derived from
# what sits in $retired, so a rerun, or a run that follows an earlier partial one, leaves each moved part listed exactly once.
# No record is written when nothing was ever retired.
set -eu
if [ "$#" -ne 0 ]; then
    echo "usage: retire-v1.sh" >&2
    exit 30
fi
shim="$HOME/.local/bin/temper"
lib="$HOME/.local/lib/temper"
retired="$HOME/.local/lib/temper-v1-retired"
v2_shim="$HOME/.temper/cli/bin/temper"

# the record: a part is listed when it sits in the retired dir and its original path no longer holds v1's copy
write_moves() {
    record=""
    tab=$(printf '\t')
    if { [ -e "$retired/bin/temper" ] || [ -L "$retired/bin/temper" ]; } \
        && { { [ ! -e "$shim" ] && [ ! -L "$shim" ]; } || { [ -L "$shim" ] && [ "$(readlink "$shim")" = "$v2_shim" ]; }; }; then
        record="$shim$tab$retired/bin/temper
"
    fi
    if { [ -e "$retired/lib" ] || [ -L "$retired/lib" ]; } && [ ! -e "$lib" ] && [ ! -L "$lib" ]; then
        record="$record$lib$tab$retired/lib
"
    fi
    if [ -n "$record" ]; then
        printf '%s' "$record" > "$retired/MOVES.tmp"
        mv "$retired/MOVES.tmp" "$retired/MOVES"
    fi
}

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
    write_moves
fi
if [ "$move_lib" = yes ]; then
    mkdir -p "$retired"
    mv "$lib" "$retired/lib"
    echo "retire-v1: moved $lib -> $retired/lib"
    write_moves
fi
if [ "$move_shim" = no ] && [ "$move_lib" = no ]; then
    echo "retire-v1: nothing to retire"
    if [ -d "$retired" ]; then
        write_moves
    fi
fi
