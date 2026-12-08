#!/usr/bin/env bash
# install-bb-fields.sh -- installs the reviewed ops/bb/bb-build (ticket owner fields, T3), ops/bb/bb-tickets and, since
# 2026-11-09 (orphan-ticket fix), ops/bb/bb-queue-lib.sh and ops/bb/bb-queue into ~/tools on bb hosts. Since 2026-11-11 (queue
# tools: load gate, port groups) the set also holds bb-hold, bb-wait, bb-netns-run and bb-portgroup.py, which the new bb-build and
# bb-queue call. Since the bb-mutate batch fix it also holds bb-mutate (the mutation-testing harness; nothing else calls it). Since the incremental build (bb-build --since) it also holds bb-modules.py, which bb-build calls and which imports bb-portgroup.py from its own directory. Since issue #48 it also holds bb-await (the one bounded wait for agent lanes). Since issue #53 bb-queue-lib.sh holds grants while MemAvailable is below a per-host floor, and bb-queue shows that gate. Since 2026-11-20 it also holds bb-result (the one-screen summary of a finished ticket: verdict, test counts, first failure) and bb-build prints its usage for --help. Since 2026-11-19 it also holds bb-jbct-bootstrap (the helper bb-build calls before a jbct run). Since issue #56 it also bounds grants by a per-host reactor cap (~/work/max-reactors) and subtracts off-queue JVM headroom from MemAvailable; bb-queue shows the cap. Since the 2026-11-19 CTO ruling the cap counts the queue's LAUNCH LEDGER (bb-build and bb-hold record each launch), never a process pattern. The host's operator runs it, after the diff and md5s have been reviewed. Nothing in a build or a test ever runs it against a real host.
#
# Usage: install-bb-fields.sh user@address [user@address ...]     at least one target; there is no default host
#   Each target matches ^[a-z_][a-z0-9_-]{0,31}@[A-Za-z0-9.:-]+$. The md5 precondition is PER HOST: a host whose files differ
#   (a cloudbb copy may have diverged) is refused; the install never merges.
#   Ssh: ssh -i <key> -o BatchMode=yes -o ConnectTimeout=15 <target> <cmd>, <key> from the `key` line of the bb host config
#   (~/.config/bb-temper/hosts or BB_TEMPER_HOSTS; ops/bb/hosts.example; none: exit 78). BB_INSTALL_SSH (tests only) replaces
#   everything before <target>, and then no config is read.
# Phase 0, local: the seventeen files of ops/bb (next to this script) named below must be the pinned reviewed files, else exit 65
#   with no ssh made.
# Phase 1, read-only, EVERY target first: installed bb-build is one of BB_BUILD_OLD|MID|PREV|LIVE|PRE31|PRERC|PREVIA|PREMEM|PRECAP|PREJBCT|PREHELP|PRESINCE|PREFIELDS|PRESESSION|PRE80|PRE76|PRE86|PRE90|PRE91|PRE102|PRE112|PRE116|PRE133|PRE131|PRE164|PRES0A|NEW, bb-queue-lib.sh one of BB_LIB_OLD|PREV|PRERC|PREMEM|PRECAP|PREOFFQ|PRELEDGER|PRE80|PRE88|PRE90|PRE116|PRE130|PRE164|PRES0A|NEW,
#   bb-queue one of BB_QUEUE_OLD|PREV|LIVE|PRE31|PRERC|PREVIA|PREMEM|PRECAP|PREOFFQ|PRELEDGER|PRE80|PRE90|NEW, bb-tickets is absent, BB_TICKETS_OLD|PRE31|PREOFFQ|NEW, bb-hold is absent, BB_HOLD_OLD (the 2026-11-09
#   host snapshot), BB_HOLD_PRELEDGER, BB_HOLD_PRE90, BB_HOLD_PRES0A or BB_HOLD_NEW, bb-wait is absent, BB_WAIT_PRERC, BB_WAIT_PREREFUSED, BB_WAIT_PRE80, BB_WAIT_PRE90, BB_WAIT_PRE131 or its NEW, bb-await is absent, BB_AWAIT_PREREFUSED, BB_AWAIT_PRE90, BB_AWAIT_PRE131 or BB_AWAIT_NEW, bb-netns-run is absent, BB_NETNS_PREV, BB_NETNS_PREMOUNTS or BB_NETNS_NEW, bb-portgroup.py is absent, BB_PORTGROUP_PREV, BB_PORTGROUP_PRESINCE or BB_PORTGROUP_NEW, bb-modules.py is absent, BB_MODULES_PRE112 or BB_MODULES_NEW, bb-mutate is absent, BB_MUTATE_OLD, BB_MUTATE_PREVIA, BB_MUTATE_PRE97, BB_MUTATE_PRE100, BB_MUTATE_PRE116, BB_MUTATE_PRE135, BB_MUTATE_PRE167 or BB_MUTATE_NEW, bb-jbct-bootstrap is absent or BB_JBCTBOOT_NEW, bb-result is absent, BB_RESULT_PRECP, BB_RESULT_PRE80, BB_RESULT_PRE131 or BB_RESULT_NEW, bb-co-gc is absent, BB_COGC_PRE154 or BB_COGC_NEW, bb-test is absent, BB_TEST_PRE76, BB_TEST_PRE86 or BB_TEST_NEW, and bb-cp-record and bb-testcount (the bb-test lane) are absent or their NEW pin. Any mismatch prints `refused <target> <file> installed=<md5|absent>
#   expected=<pin>[|<pin>...]` (every accepted pin except `absent`, in the order above) for every mismatch on every target and exits 65 having written nothing anywhere; an unreachable target is 69.
# Phase 2, per target and per file to change (bb-cp-record, bb-test, bb-testcount, bb-tickets, bb-hold, bb-wait, bb-await, bb-netns-run, bb-portgroup.py, bb-modules.py, bb-jbct-bootstrap, bb-result, bb-co-gc, bb-queue-lib.sh, bb-queue,
#   then bb-build, then bb-mutate: the helpers and the lib before the tools that call or source them; bb-build calls bb-cp-record; bb-mutate after
#   bb-build, which takes its BB_ORDER_AT/BB_DRIVER_*/BB_MUTANT_BOUND out of the build's environment, #116; a rollback from the .bak files goes in the reverse order: bb-mutate, bb-build, lib; a ticket still WAITING when bb-build is rolled back runs WITHOUT its bound=: its waiter starts the bound runner from the bb-build file of the grant, which is then the one before #116 and has no __bound mode), one remote `bash -s` script: receive the file as
#   ~/tools/<f>.new (base64 on stdin); its md5 must be the pinned one; re-check that the installed file is still what phase 1
#   saw (closes the race with phase 1); chmod 0755; cp -p an existing file (not bb-tickets) to <f>.bak-<oldmd5> (an existing .bak of that name is
#   kept; the older .pre-* / .bak-* backups are never touched); mv -f .new into place. The mv is atomic, so a running
#   `bb-build __run` waiter keeps reading the old inode instead of changing bytes under it.
# Output per file: `installed <target> <f> before=<md5|absent> after=<md5>` or `unchanged <target> <f> <md5>`.
# Exit: 0 done or nothing to do; 2 usage (no target or a bad one); 78 no ssh key configured; 65 refused (phase 2: a re-check refusal on the named target); 69 unreachable in
#   phase 1; 74 a phase-2 failure (files already moved stay installed; each mv was whole).
# Uninstall: mv -f ~/tools/bb-build.bak-999aa32577930aaf715ed4ce7c31fe02 ~/tools/bb-build; rm -f ~/tools/bb-tickets ~/tools/bb-cp-record ~/tools/bb-test ~/tools/bb-testcount
#   mv -f ~/tools/bb-queue-lib.sh.bak-814400ff1d980be4b2da3e8e0ec62644 ~/tools/bb-queue-lib.sh
#   mv -f ~/tools/bb-queue.bak-7efbfbecb9739fed35223cdc97eb185d ~/tools/bb-queue
#   rm -f ~/tools/bb-modules.py   (absent before its first install; bb-build then refuses --since, nothing else changes)
#   (a host moved on to the 2026-11-11 set: restore each file from its <f>.bak-<oldmd5>, and rm -f the files that were absent before)
set -euo pipefail

readonly BB_BUILD_OLD=999aa32577930aaf715ed4ce7c31fe02
readonly BB_LIB_OLD=814400ff1d980be4b2da3e8e0ec62644
readonly BB_LIB_PREV=621b2252c3da05e7dd1161d076908864   # the 2026-11-09 orphan-ticket version (cloudbb-3 holds it)
readonly BB_LIB_PRERC=d890115b62a8af7583a18a7eddd75bab   # live on all four hosts from 2026-11-12: the ticket rc= is read from .bb/rc (replaced by the exit-status record)
readonly BB_LIB_PREMEM=a8fb757b12597e167b9804f7d14327e0   # the #42 version: no memory floor (issue #53)
readonly BB_LIB_PRECAP=cca5e8cd6942f988bb932f37f4de93e1   # the #53 version: no host reactor cap, no off-queue JVM headroom (issue #56)
readonly BB_LIB_PREOFFQ=e1b318e7bef1d4acff934b041d5ecc1a   # the #56/#64 version: no off-queue reactor list (2026-11-20); the cap counts reactors by process pattern
readonly BB_LIB_PRELEDGER=2569b8af2cf8acc063024e553be66a93   # the #66 version: the cap counts reactors by process pattern (replaced by the launch ledger)
readonly BB_LIB_PRE80=e607b50fda23b34c7468cd89d0e9f247   # the #70 version: no run_ticket/run_current (issue #80)
readonly BB_LIB_PRE88=f5bd1cc5ac79506f341a414b79558852   # the #81 version: pick re-reads the ledger after reap kept a running ticket (issue #88)
readonly BB_LIB_PRE90=745b72b5d32d6c7e8fd81c889edc81b1   # the #88 version: pick reads the reap count from the global REAP_LAUNCHES (issue #90)
readonly BB_LIB_PRE116=bca5488e9abb94003471286f2ac35ca5   # the version before #116: order() has no order_at= and no driver check
readonly BB_LIB_PRE130=7d5898b17a56ef5552fd0d80fc4f1dd2   # the version before #130: no queue claims to come, no grant record
readonly BB_LIB_PRE164=ff55f07636c5c10541a38aee9f50da87   # the version before #164: the bound runner's stop rounds signal the waiter's own helper processes
readonly BB_LIB_PRES0A=4656e835ab96db419f00ff9883afc43e   # the version before S0A: no closed_v2 function
readonly BB_LIB_PRE189=7090a265b065a743117237f8fc8bef34   # the version before #189: the report directories are spelled in the tool itself
readonly BB_LIB_PRESNAP=6d775fce5dd6b003377182d848a08a0e   # the version before O-1207-QUEUE2: reap reads the process table once per waiting ticket
readonly BB_LIB_NEW=701ad7440e715ca016a4b3323b5d75d4
readonly BB_QUEUE_OLD=7efbfbecb9739fed35223cdc97eb185d
readonly BB_QUEUE_PREV=a04b7be02f840d4f1e2bd19c54c52b3f
readonly BB_QUEUE_LIVE=af86457ae18f4ca331e47137cd088bc7   # what the 2026-11-11 hosts run: its header says `group tickets running:`, which the worker cannot parse
readonly BB_QUEUE_PRE31=45514cb5a7e737fc773929812bcdc5f7   # live on all four hosts since 2026-11-12: no [no-requireDocker] mark
readonly BB_QUEUE_PRERC=5691f8d57fc2d88e18d23ab33fc98b75   # live on all four hosts from 2026-11-12: the ticket rc= is read from .bb/rc (replaced by the exit-status record)
readonly BB_QUEUE_PREVIA=617b0bff8c73753e4a8e8b57201192ab   # live from the 2026-11-13 install: no [mutant <id>] mark (issue #46)
readonly BB_QUEUE_PREMEM=de6c69845c05e97f1234b4b4977f1b52   # the #46 version: no MEMORY GATE line, no [granted by memory override] mark (issue #53)
readonly BB_QUEUE_PRECAP=841403902eeb4af490300f8f56011c8e   # the #53 version: no HOST CAP line (issue #56)
readonly BB_QUEUE_PREOFFQ=fcbdc6cf8130550b57f83ebb00ef859b   # the #56/#64 version: no `offq` subcommand, the "+ N reactor(s)" count is reactors minus tickets (2026-11-20)
readonly BB_QUEUE_PRELEDGER=9cb677b671867eecdf90c9514bbd0732   # the #66 version: no queue-launches count in the RUNNING line
readonly BB_QUEUE_PRE80=6d96fab85663b88fa2d0b9b0214d4b59   # the #70 version: too_late compares inline (issue #80)
readonly BB_QUEUE_PRE90=b0dc5f1a6b36301d003fa1804bebeb14   # the #88 version: `bb-queue reap` calls a reap that printed nothing (issue #90)
readonly BB_QUEUE_NEW=9e783569ef1d3ad9ca43196daa3dfc68
readonly BB_BUILD_MID=a1100c916b866ad3716bc4095ddb1991   # the T3 fields version, before the waiter's first-writer-wins guard
readonly BB_BUILD_PREV=cae49573d06f632d3081f7d5be1e9b66
readonly BB_BUILD_LIVE=015b2a2261a6789c5af215b3745a2b84   # what c3/c4/d1 run since 2026-11-11: no requireDocker flag
readonly BB_BUILD_PRE31=6abf8a6e0ae685dd7dbf32372f317883   # live on all four hosts since 2026-11-12: requireDocker flag always on
readonly BB_BUILD_PRERC=50920a7137f237aaa512d84d117ad4f2   # live on all four hosts from 2026-11-12: the ticket rc= is read from .bb/rc (replaced by the exit-status record)
readonly BB_BUILD_PREVIA=01e0bc34ea0effa8a8273a781f8ea52d   # live from the 2026-11-13 install: no via= ticket field (issue #46)
readonly BB_BUILD_PREMEM=eb10b2f4ea6c244444e95aa56bcf7e09
readonly BB_BUILD_PRECAP=8478b2174ce3ff6de293b55a283e3ce7   # the #53 version: comments only differ (issue #56)
readonly BB_BUILD_PREJBCT=12c68a554862caa672f7211456dfc84c   # the #56 version: no jbct plugin bootstrap hook, no bb-cp-record hook, no BB_LAUNCH
readonly BB_BUILD_PREHELP=a942996fc17ef7851bac693f135defc2   # the #64/#66 version: no --help, no bb-cp-record hook, no BB_LAUNCH, no launch ledger (bb-test lane)
readonly BB_BUILD_PRESINCE=24183c7d359b4030faeef894bbe4ba52   # the #67 version, live on every host from 2026-11-21: --help and bb-result, no --since (docs/bb-build-once-design.md section 1), no bb-cp-record hook, no launch ledger
readonly BB_BUILD_PREFIELDS=399f2414202fb5b9676960ff5b1ffece   # the #63 version: a full session triple overwrote since=/modules= (issue #75); no bb-cp-record hook, no BB_LAUNCH, no launch ledger
readonly BB_BUILD_PRESESSION=2810f93c875ad9a106c2cda284babb81   # the #79 version: session fields fixed with +=, no bb-cp-record hook, no BB_LAUNCH, no launch ledger (bb-test lane)
readonly BB_BUILD_PRE80=dafd74a3ea2fec81b1a3d39067422f6a   # the #70 version: dedup identifies a run by its start second (issue #80)
readonly BB_BUILD_PRE76=2f349b869a02dcfec552ab0b8b1f972c   # the #80/#81 version: bb-test's launch writes its ticket fields into the queue (issue #76)
readonly BB_BUILD_PRE86=ad84d8ec0f36096b0de9b4f29142f730   # the #83/#85 version: an rc-0 run whose selected test class ran 0 testcases stays rc 0 (issue #86)
readonly BB_BUILD_PRE90=ad84d8ec0f36096b0de9b4f29142f730   # the #88 version: the waiter calls pick without the reap count (issue #90)
readonly BB_BUILD_PRE91=12f2c9b52c09724be2a07e8058bc6a43   # the #91 version: the waiter passes reap's count to pick; an rc-0 run that ran 0 testcases stays rc 0 (issue #86)
readonly BB_BUILD_PRE102=0b01f3522843051950e95ba6e52ec5e3   # the #86/#91 version: the args guards pipe printf into grep -q, so a long arg list can make a guard miss its match under pipefail (issue #102)
readonly BB_BUILD_PRE112=b10f1e002113eafa50a05b8f4fe58eae   # the #102 version: -pl without -am is queued although a reactor dependency is not installed (issue #112)
readonly BB_BUILD_PRE116=f1478564c91a6ab3544d1a7c9efec568   # the version before #116: mutant tickets carry no order_at= and have no one-per-owner rule
readonly BB_BUILD_PRE133=cfb4be8d2cd1261867572e7318b04850   # the version before #133: a token in both -Dtest and -Dit.test is counted per plugin
readonly BB_BUILD_PRE131=b3afd3d43fe1ad156640bb9b534ac19e   # the version before #131: no kernel window in the ticket, a repeated test goal is queued
readonly BB_BUILD_PRE164=c81e1cf4c486125dd48d91f31be498a2   # the version before #164: the bound runner stops the waiter's whole tree, its end-read substitutions included
readonly BB_BUILD_PRES0A=fa062c0204d90ca88d51000f3e47d2c2   # the version before S0A: no CLOSED-V2 refusal at the enqueue site or on the BB_QUEUE=0 path
readonly BB_BUILD_PRE189=6fe19e6012ef416d55e920201b8d41bc   # the version before #189: the report directories are spelled in the tool itself
readonly BB_BUILD_NEW=07ae406dcb126a628dbb3362ef9165b3
# bb-jbct-bootstrap: absent on every host before its first install; bb-build calls it, so it is installed first.
readonly BB_JBCTBOOT_NEW=3e5396ecee48b99949456cf805df1e60
# bb-result: absent on every host before its first install. No trailing comment on a pin line: bb-drift reads it by pattern.
readonly BB_RESULT_PRECP=2b99dd5c414175c4fd40a9836da76298   # the #67 version, live on every host from 2026-11-20: no refused verdict line
# the #70 bb-result: it identifies the checkout's run by .bb/start (issue #80)
readonly BB_RESULT_PRE80=f4505867d09a1b3946280944678757ba
# the version before #131: no outcome line for rc 124 or 137
readonly BB_RESULT_PRE131=72f89894ab1a7ddb3cf9b78a4bd2d4b8
readonly BB_RESULT_PRE189=d20323d47f653a16ec335c6983d2facc   # the version before #189: the report directories are spelled in the tool itself
readonly BB_RESULT_NEW=4ddf2c90be0bd7cec4281f0a8c08a389
# bb-co-gc (#113): absent on every host before its first install; nothing else calls it. No trailing comment on a pin line: bb-drift reads it by pattern.
# the version before #154: no --hours, no pressure floor
readonly BB_COGC_PRE154=3d5b04a7875496e37288c9ae21cab701
readonly BB_COGC_NEW=5113495da188c07e9d1e477cbdbf3388
readonly BB_TICKETS_OLD=472cd816644fe0ee0902b8da3d33de8e   # before the per-ticket progressAt (issue #10)
readonly BB_TICKETS_PRE31=e1aeba98541ba781295001f956b08c8d   # live since 2026-11-12: drops a ticket key with a capital letter
readonly BB_TICKETS_PREOFFQ=6174119f0cd567c5dc462d1e063c6214   # the #31 version: no `offq` in the trailer (2026-11-20)
readonly BB_TICKETS_PRE189=8d34d9dc9ab2a4f867af863ec21be77e   # the version before #189: the report directories are spelled in the tool itself
readonly BB_TICKETS_NEW=ae4669d2b3624dc7d39d340de3c6f605
readonly BB_HOLD_OLD=0bc2401b6e94fd05b66e1df04387e2ac   # the 2026-11-09 host snapshot
readonly BB_HOLD_PRELEDGER=3561bb8e22fc2f7f3e98dc795f31eecb   # the #56 version: its slot was counted by pattern, not recorded in the launch ledger
readonly BB_HOLD_PRE90=c8c6947d1de945e38c5cf08f8448dae9   # the #88 version: bb-hold calls pick without the reap count (issue #90)
readonly BB_HOLD_PRES0A=57e7a424652a5b547b4671d267c34a6f   # the version before S0A: no CLOSED-V2 refusal at the enqueue site
readonly BB_HOLD_NEW=ddde8a680ff1cd0934d0a1028e121105
readonly BB_WAIT_PRERC=da248f0b4f9248f2bfed64330b3ca66e   # live on all four hosts from 2026-11-12: the ticket rc= is read from .bb/rc (replaced by the exit-status record)
readonly BB_WAIT_PREREFUSED=d5b0ff8d43994a78cd188b4a41fcd995
# the #70 bb-wait: the RC-MISMATCH check compares .bb/start with the ticket's started= (issue #80)
readonly BB_WAIT_PRE80=d742e51de2f05b57a422143d0ef0ab01
readonly BB_WAIT_PRE90=c402db0acb3822afe2b637a130d40298   # the #88 version: its bare reap leaked reap's launch count to stdout (issue #90)
readonly BB_WAIT_PRE131=8f7903a0bd8ef3a2de4f10fdb38d0950   # the version before #131: no outcome line after the ticket line
readonly BB_WAIT_NEW=94bd91aadc580b7021e2eefaaaa68ceb
# bb-await (issue #48): absent on every host before its first install. No trailing comment on a pin line: bb-drift reads it by pattern.
readonly BB_AWAIT_PREREFUSED=56523085fccf5678eb7c208e7352c11b
# the #88 bb-await: its bare reap leaked reap's launch count to stdout before the ticket= line (issue #90)
readonly BB_AWAIT_PRE90=c170d09c8d379f16849fc59ea094a72d
# the version before #131: no outcome line after the ticket line
readonly BB_AWAIT_PRE131=be58983d6f54fe48b144d06ae6108c5b
readonly BB_AWAIT_NEW=5e6d3abf5b7b7c2bff1dc9f39d79f290
readonly BB_NETNS_PREV=9661165d4ef938ea43eec5b8d2d619d9   # 2026-11-11: no docker socket in the container; live on c3/c4/d1
readonly BB_NETNS_PREMOUNTS=bf05b7c51c2f7863ee685a195273e195   # 2026-11-12: docker socket, but the whole $HOME mounted rw (#76); live on all four hosts
readonly BB_NETNS_NEW=5faf98d501202f9d0f705a392ce172ed
readonly BB_PORTGROUP_PREV=a93ade2ff7dddcc75cee3d4169a08499   # the 2026-11-09 host snapshot, live on c4/d1 since 2026-11-11
readonly BB_PORTGROUP_PRESINCE=884caf3cf37b12cf5cf1d97e96f76a4c   # before the pom walk and closures were factored out for bb-modules.py
readonly BB_PORTGROUP_NEW=8ad1c6dbe2044f984814c2b19645c48b
readonly BB_MODULES_PRE112=9c668381f2a161c24a9b5d55cccc4945   # the #102 version, without --installed (issue #112); absent on every host before its first install
readonly BB_MODULES_NEW=f5aa74084700341590702b06dcc96738
# The bb-test lane helpers: absent on every host before their first install. No trailing comment on a pin line: bb-drift reads it by pattern.
readonly BB_CPRECORD_NEW=3a75a8750a940c983170a43c6c8611b0
# BB_TEST_PRE76: the #80/#81 bb-test (its launch reads and writes ~/work/queue, issue #76); live on the hosts
readonly BB_TEST_PRE76=4a3022874afe57bbaea792a53c063f7e
# BB_TEST_PRE86: the #76 bb-test (java runs with --fail-if-no-tests; bb-build does not count a launch's testcases, issue #86)
readonly BB_TEST_PRE86=13f8e8c9a2e098dbf67cc478cf4e8928
# BB_TEST_PRE189: the version before #189 (its header names the report directory spelling the gate refuses)
readonly BB_TEST_PRE189=8575f788316f02e0030574d4bc497a56
readonly BB_TEST_NEW=5e3acb33c604cea8f398572b97137e0b
readonly BB_TESTCOUNT_NEW=7ef8a4c3eba2a517146eed6d7ac31511
readonly BB_MUTATE_OLD=f9bfbd37c5feafe67995f6716e8fecb0   # the host snapshot, identical on all four hosts: batch credit unsound for multi-module specs
readonly BB_MUTATE_PREVIA=2c341d44d428ba445db7ea03ee90af64   # the batch-sound version (#41): does not export BB_VIA (issue #46)
readonly BB_MUTATE_PRE97=130f094861c0f835869ff42230d7bffb   # a batch is credited from a build with failures (issue #97)
readonly BB_MUTATE_PRE100=4869a07cdaf3252905ceb0800c64cda7   # a solo build failing only unlisted tests reads SURVIVED (issue #100); live on hosts or pending install (#98)
readonly BB_MUTATE_PRE116=3dc63455b03b7f166ec18e29bf9da25f   # the version before #116: passes no BB_ORDER_AT and takes one mutant ticket per driver
readonly BB_MUTATE_PRE135=1b28a7ca8f1c76edd7e4f675224443cf   # the version before #135: a missing or broken spec, a preflight refusal or an unforeseen exception before the first flush leaves no results.md
readonly BB_MUTATE_PRE167=6dc719651af0f2db2ced9b6960f3b876   # the version before #167/#162: no compile preflight (a batch with an unappliable or non-compiling mutant ran its control), a constant `complete` end marker, no -Dmaven.test.failure.ignore on multi-module mutant builds
readonly BB_MUTATE_PRE189=ba2cb5d2fbc0237734f4a6ec14ebde64   # the version before #189: the report directories are spelled in the tool itself
readonly BB_MUTATE_NEW=807651c89ef5fc732ae78bb583ddc46d
readonly TARGET_RE='^[a-z_][a-z0-9_-]{0,31}@[A-Za-z0-9.:-]+$'

HERE=$(cd "$(dirname "$0")" && pwd)

md5_of() {
  if command -v md5sum > /dev/null 2>&1; then md5sum < "$1" | cut -d' ' -f1; else md5 -q "$1"; fi
}

[ $# -gt 0 ] || { echo "usage: install-bb-fields.sh user@address [user@address ...] (no default host)" >&2; exit 2; }
targets=("$@")
for t in "${targets[@]}"; do
  [[ $t =~ $TARGET_RE ]] || { echo "install-bb-fields: bad target '$t' (user@address)" >&2; exit 2; }
done

# The files, in install order (helpers and the lib before the tools that call or source them), with what each may be on a host.
# absent_ok: the file may be missing. bash 3.2 compatible: no associative arrays.
FILES=(bb-cp-record bb-test bb-testcount bb-tickets bb-hold bb-wait bb-await bb-netns-run bb-portgroup.py bb-modules.py bb-jbct-bootstrap bb-result bb-co-gc bb-queue-lib.sh bb-queue bb-build bb-mutate)
PROBE_ORDER=(bb-cp-record bb-test bb-testcount bb-build bb-queue-lib.sh bb-queue bb-tickets bb-hold bb-wait bb-await bb-netns-run bb-portgroup.py bb-modules.py bb-mutate bb-jbct-bootstrap bb-result bb-co-gc)   # refusal lines come in this order
new_of() {
  case $1 in
    bb-build) echo "$BB_BUILD_NEW" ;; bb-queue-lib.sh) echo "$BB_LIB_NEW" ;; bb-queue) echo "$BB_QUEUE_NEW" ;;
    bb-tickets) echo "$BB_TICKETS_NEW" ;; bb-hold) echo "$BB_HOLD_NEW" ;; bb-wait) echo "$BB_WAIT_NEW" ;; bb-await) echo "$BB_AWAIT_NEW" ;;
    bb-netns-run) echo "$BB_NETNS_NEW" ;; bb-portgroup.py) echo "$BB_PORTGROUP_NEW" ;;
    bb-modules.py) echo "$BB_MODULES_NEW" ;;
    bb-mutate) echo "$BB_MUTATE_NEW" ;;
    bb-cp-record) echo "$BB_CPRECORD_NEW" ;; bb-test) echo "$BB_TEST_NEW" ;; bb-testcount) echo "$BB_TESTCOUNT_NEW" ;;
    bb-jbct-bootstrap) echo "$BB_JBCTBOOT_NEW" ;;
    bb-result) echo "$BB_RESULT_NEW" ;;
    bb-co-gc) echo "$BB_COGC_NEW" ;;
  esac
}
accepted_of() {  # the md5s a host may hold besides absent, in the order the refusal names them
  case $1 in
    bb-build) echo "$BB_BUILD_OLD $BB_BUILD_MID $BB_BUILD_PREV $BB_BUILD_LIVE $BB_BUILD_PRE31 $BB_BUILD_PRERC $BB_BUILD_PREVIA $BB_BUILD_PREMEM $BB_BUILD_PRECAP $BB_BUILD_PREJBCT $BB_BUILD_PREHELP $BB_BUILD_PRESINCE $BB_BUILD_PREFIELDS $BB_BUILD_PRESESSION $BB_BUILD_PRE80 $BB_BUILD_PRE76 $BB_BUILD_PRE86 $BB_BUILD_PRE90 $BB_BUILD_PRE91 $BB_BUILD_PRE102 $BB_BUILD_PRE112 $BB_BUILD_PRE116 $BB_BUILD_PRE133 $BB_BUILD_PRE131 $BB_BUILD_PRE164 $BB_BUILD_PRES0A $BB_BUILD_PRE189 $BB_BUILD_NEW" ;;
    bb-queue-lib.sh) echo "$BB_LIB_OLD $BB_LIB_PREV $BB_LIB_PRERC $BB_LIB_PREMEM $BB_LIB_PRECAP $BB_LIB_PREOFFQ $BB_LIB_PRELEDGER $BB_LIB_PRE80 $BB_LIB_PRE88 $BB_LIB_PRE90 $BB_LIB_PRE116 $BB_LIB_PRE130 $BB_LIB_PRE164 $BB_LIB_PRES0A $BB_LIB_PRE189 $BB_LIB_PRESNAP $BB_LIB_NEW" ;;
    bb-queue) echo "$BB_QUEUE_OLD $BB_QUEUE_PREV $BB_QUEUE_LIVE $BB_QUEUE_PRE31 $BB_QUEUE_PRERC $BB_QUEUE_PREVIA $BB_QUEUE_PREMEM $BB_QUEUE_PRECAP $BB_QUEUE_PREOFFQ $BB_QUEUE_PRELEDGER $BB_QUEUE_PRE80 $BB_QUEUE_PRE90 $BB_QUEUE_NEW" ;;
    bb-hold) echo "$BB_HOLD_OLD $BB_HOLD_PRELEDGER $BB_HOLD_PRE90 $BB_HOLD_PRES0A $BB_HOLD_NEW" ;;
    bb-tickets) echo "$BB_TICKETS_OLD $BB_TICKETS_PRE31 $BB_TICKETS_PREOFFQ $BB_TICKETS_PRE189 $BB_TICKETS_NEW" ;;
    bb-portgroup.py) echo "$BB_PORTGROUP_PREV $BB_PORTGROUP_PRESINCE $BB_PORTGROUP_NEW" ;;
    bb-modules.py) echo "$BB_MODULES_PRE112 $BB_MODULES_NEW" ;;
    bb-netns-run) echo "$BB_NETNS_PREV $BB_NETNS_PREMOUNTS $BB_NETNS_NEW" ;;
    bb-wait) echo "$BB_WAIT_PRERC $BB_WAIT_PREREFUSED $BB_WAIT_PRE80 $BB_WAIT_PRE90 $BB_WAIT_PRE131 $BB_WAIT_NEW" ;;
    bb-await) echo "$BB_AWAIT_PREREFUSED $BB_AWAIT_PRE90 $BB_AWAIT_PRE131 $BB_AWAIT_NEW" ;;
    bb-mutate) echo "$BB_MUTATE_OLD $BB_MUTATE_PREVIA $BB_MUTATE_PRE97 $BB_MUTATE_PRE100 $BB_MUTATE_PRE116 $BB_MUTATE_PRE135 $BB_MUTATE_PRE167 $BB_MUTATE_PRE189 $BB_MUTATE_NEW" ;;
    bb-result) echo "$BB_RESULT_PRECP $BB_RESULT_PRE80 $BB_RESULT_PRE131 $BB_RESULT_PRE189 $BB_RESULT_NEW" ;;
    bb-test) echo "$BB_TEST_PRE76 $BB_TEST_PRE86 $BB_TEST_PRE189 $BB_TEST_NEW" ;;
    bb-co-gc) echo "$BB_COGC_PRE154 $BB_COGC_NEW" ;;
    *) new_of "$1" ;;
  esac
}
absent_ok() { case $1 in bb-build|bb-queue-lib.sh|bb-queue) return 1 ;; *) return 0 ;; esac; }
file_index() { local i=0 f; for f in "${FILES[@]}"; do [ "$f" = "$1" ] && { echo "$i"; return; }; i=$((i + 1)); done; }

# ---- phase 0: the local files are the reviewed ones
for f in "${FILES[@]}"; do
  [ "$(md5_of "$HERE/$f")" = "$(new_of "$f")" ] || { echo "install-bb-fields: local file is not the reviewed one" >&2; exit 65; }
done

if [ -n "${BB_INSTALL_SSH:-}" ]; then
  read -r -a SSH <<< "$BB_INSTALL_SSH"
else
  hosts=${BB_TEMPER_HOSTS:-$HOME/.config/bb-temper/hosts}; key=
  if [ -r "$hosts" ]; then
    dup=$(awk '{ sub(/\r$/, ""); sub(/#.*/, "") } $1 == "key" && NF == 2 && ++n == 2 { print NR; exit }' "$hosts")
    [ -z "$dup" ] || { echo "install-bb-fields: $hosts: line $dup: key is listed twice" >&2; exit 78; }
    key=$(awk '{ sub(/\r$/, ""); sub(/#.*/, "") } $1 == "key" && NF == 2 { v = $2 } END { print v }' "$hosts")
  fi
  case $key in '~/'*) key=$HOME/${key#'~/'} ;; esac
  [ -n "$key" ] || { echo "install-bb-fields: no ssh key: no 'key <path>' line in $hosts" >&2; exit 78; }
  SSH=(ssh -i "$key" -o BatchMode=yes -o ConnectTimeout=15)
fi

# ---- phase 1: read-only, every target
PROBE='for f in bb-cp-record bb-test bb-testcount bb-build bb-queue-lib.sh bb-queue bb-tickets bb-hold bb-wait bb-await bb-netns-run bb-portgroup.py bb-modules.py bb-mutate bb-jbct-bootstrap bb-result bb-co-gc; do
  if [ -f "$HOME/tools/$f" ]; then printf "%s %s\n" "$f" "$(md5sum < "$HOME/tools/$f" | cut -d" " -f1)"; else printf "%s absent\n" "$f"; fi
done'
INST=()   # per target and file (FILES order): the installed md5 (or absent), as phase 1 saw it, at index target * ${#FILES[@]} + file
refused=0
i=0
for t in "${targets[@]}"; do
  if ! out=$("${SSH[@]}" "$t" bash -s <<< "$PROBE"); then
    echo "install-bb-fields: $t unreachable (phase 1); nothing written" >&2; exit 69
  fi
  for f in "${PROBE_ORDER[@]}"; do
    m=$(printf '%s\n' "$out" | awk -v f="$f" '$1 == f { print $2 }' | head -n 1)
    [ -n "$m" ] || { echo "install-bb-fields: $t gave no answer for $f; nothing written" >&2; exit 69; }
    INST[i * ${#FILES[@]} + $(file_index "$f")]=$m
    ok=0; pins=
    for p in $(accepted_of "$f"); do
      [ "$m" != "$p" ] || ok=1
      pins=${pins:+$pins|}$p
    done
    if [ "$m" = absent ] && absent_ok "$f"; then ok=1; fi
    if [ "$ok" = 0 ]; then echo "refused $t $f installed=$m expected=$pins"; refused=1; fi
  done
  i=$((i + 1))
done
[ "$refused" = 0 ] || { echo "install-bb-fields: refused; nothing written on any target" >&2; exit 65; }

# ---- phase 2: per target, per file to change
REMOTE_HEAD='set -eu
umask 022
f=$1; new=$2; old=$3; d=$HOME/tools
trap '"'"'rm -f "$d/$f.new"'"'"' EXIT
base64 -d > "$d/$f.new" <<'"'"'PAYLOAD'"'"''
REMOTE_TAIL='got=$(md5sum < "$d/$f.new" | cut -d" " -f1)
[ "$got" = "$new" ] || { echo "payload md5 $got is not $new" >&2; exit 65; }
if [ -f "$d/$f" ]; then cur=$(md5sum < "$d/$f" | cut -d" " -f1); else cur=absent; fi
[ "$cur" = "$old" ] || { echo "$f changed since phase 1: $cur, expected $old" >&2; exit 65; }
chmod 0755 "$d/$f.new"
if [ "$old" != absent ] && [ "$f" != bb-tickets ]; then [ -e "$d/$f.bak-$old" ] || cp -p "$d/$f" "$d/$f.bak-$old"; fi
mv -f "$d/$f.new" "$d/$f"
md5sum < "$d/$f" | cut -d" " -f1'
install_one() {  # install_one <target> <file> <new md5> <installed md5 as phase 1 saw it>
  local t=$1 f=$2 new=$3 old=$4 script after rc errf err
  if [ "$old" = "$new" ]; then echo "unchanged $t $f $new"; return 0; fi
  script="$REMOTE_HEAD"$'\n'"$(base64 < "$HERE/$f")"$'\n'"PAYLOAD"$'\n'"$REMOTE_TAIL"
  errf=$(mktemp); rc=0; after=$("${SSH[@]}" "$t" bash -s -- "$f" "$new" "$old" <<< "$script" 2> "$errf") || rc=$?
  err=$(cat "$errf"); rm -f "$errf"; [ -z "$err" ] || echo "$err" >&2
  if [ "$rc" = 65 ]; then
    if grep -q '^payload md5 ' <<< "$err"; then echo "install-bb-fields: refused: payload md5 mismatch after transfer ($f on $t); nothing replaced" >&2
    else echo "install-bb-fields: $t $f: refused by the phase-2 re-check; nothing replaced" >&2; fi
    exit 65
  fi
  if [ "$rc" != 0 ]; then echo "install-bb-fields: $t $f: phase 2 failed (rc $rc)" >&2; exit 74; fi
  echo "installed $t $f before=$old after=$after"
}
i=0
for t in "${targets[@]}"; do
  for f in "${FILES[@]}"; do
    install_one "$t" "$f" "$(new_of "$f")" "${INST[i * ${#FILES[@]} + $(file_index "$f")]}"
  done
  i=$((i + 1))
done
