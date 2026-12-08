## Real-host run (required for any change to temper-provision, seed-host or root-io; C-R1-STOCK)

"Do not merge a provisioner that fails on the target OS." A fake that is fed the host's output proves the code reads that output; only a run on a stock Ubuntu 24.04 host proves the host prints it. Fill in the run, or write why none applies.

- [ ] Host: a rebuilt stock Ubuntu 24.04 host, named here: `<host>`; checkout at the PR head `<sha>`.
- [ ] Steps, in order (ops/v2/rehearsal/RUNBOOK.md section 3): install the LIB stand-in, `temper-provision` dry, then `temper-provision --live`. Where seed-host is absent the expected stop is exit 4 at the seed step; every step before it must pass.
- [ ] Evidence, one file per step, each holding the command line, the exit code and the full output: dry run, live run, a second live run (every step SKIP, nothing changed), and `sshd -T -C user=temper,host=x,addr=127.0.0.1` after the live run. The files are kept on the Mac under `~/temper-wt/rehearsal/<UTC date>-<pr>/` (RUNBOOK `EV`, `NN-<name>.txt`).
- [ ] Evidence path: `<path>` (a PR without a path, or with a step that stopped early at an unexpected exit, is not ready to merge).
- [ ] Output that differs from what the tests' fakes were fed (apt, sshd, find, useradd, getent) is quoted in the PR with its EV file name, and a test is added for it.

Real-host run NOT applicable because: `<reason>` (docs-only, test-only or other files than the three above).
