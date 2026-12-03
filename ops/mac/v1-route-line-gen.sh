#!/usr/bin/env bash
# v1-route-line-gen.sh <check|close> <host>: prints the owner's command line for the constructed admin route (v1-admin-route.sh),
# one line on stdout. S0A (temper v2), CTO ruling C-R10-PRECOND-2, part A.
#
#   check <h>   prints `<route> check <h>` (the route's fresh-session proof; reads and changes nothing on the host)
#   close <h>   REFUSED, and so is every other verb: the unchanged route's `close` sends `go` with no precondition read in the
#               same probe session, and the design's frame-then-go order (the digest frame before `go`) lands with r11. Until r11
#               this generator emits no close line at all, and never a bare `v1-admin-route.sh close`.
#
# <route> is $V1_ADMIN_ROUTE (default `v1-admin-route.sh`). Nothing is read from the host and nothing is run: it only prints.
# Residual (CTO ruling): an owner who types the route's close by hand bypasses this generator; that is the owner's own act.
# Exit: 0 line printed; 2 usage (unknown verb, bad or missing host, any argument beyond the verb and the host); 3 refused (close).
set -u
verb=${1:-}; h=${2:-}
route=${V1_ADMIN_ROUTE:-v1-admin-route.sh}
if [ "$verb" = close ]; then   #M:NOCLOSE
  echo "v1-route-line-gen: REFUSED: no close line until r11 (the digest frame before go); a bare '$route close' is never emitted" >&2
  exit 3
fi
[ "$#" -le 2 ] || { echo "v1-route-line-gen: takes a verb and a host, nothing more (got $# arguments)" >&2; exit 2; }   #M:ARGS
case $verb in check) ;; *) echo "usage: v1-route-line-gen.sh check <host> (close is refused until r11)" >&2; exit 2 ;; esac   #M:VERBS
case $h in ''|-*|*[!a-z0-9-]*) echo "v1-route-line-gen: bad host '$h' (lowercase letters, digits, '-')" >&2; exit 2 ;; esac   #M:HOST
printf '%q check %s\n' "$route" "$h"
