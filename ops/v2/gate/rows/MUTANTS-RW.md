# MUTANTS-RW (LEVEL A, feat/v2-rows-r134, mutants branched from 344c7c268) -- 13 of 13 killed
Runs: surefire `Rows*`, IT filter RowsNoSuchIT (ITs skipped). A kill counts only as a failed assertion in a fetched surefire report. Each mutant ran alone on its own branch.
First attempt (rw-m-NN, 14:44Z) was voided by host cloudbb-11 disk full / queue kill (wait-rc=71, or rc=1 with a failed fetch); only rw-m-01/06/08 produced reports. The rest were rerun as rw-m2-NN after the host cleanup.

| mutant | file | edit | run | killed by (assertion) |
|---|---|---|---|---|
| mut-rw-01 | RowsLint | blocks(): `step` key renamed | rw-m-01 | RowsDroppedTest#aStepLineWithAWhenNumber_isRefusedByName_inEveryRowsFile |
| mut-rw-02 | RowsLint | entries(): first-act refusal key renamed | rw-m2-02 | RowsDroppedTest#aFirstActLine_isRefusedByName |
| mut-rw-03 | RowsLint | map blocks vs HOSTS inverted | rw-m2-03 | RowsLintTest#aMissingMapBlock_isRed, #entryPointsRows_isClean |
| mut-rw-04 | RowsLint | host(): from-stage refusal disabled | rw-m2-04 | RowsDroppedTest#aHostsPartWithAFromStage_isRefusedByName |
| mut-rw-05 | RowsLint | host(): membership test inverted | rw-m2-05 | RowsLintTest#anEntryPointOnAnUnknownHost_isRed, #entryPointsRows_isClean |
| mut-rw-06 | RowsLint | derived-key message reworded | rw-m-06 | RowsLintTest#aDerivedKey_isRed |
| mut-rw-07 | derive.py | first-act drop count 3 -> 4 | rw-m2-07 | RowsPinTest#derivation_reproducesTheFiles |
| mut-rw-08 | derive.py | from-stage count 13 -> 12 | rw-m-08 | RowsPinTest#derivation_reproducesTheFiles |
| mut-rw-09 | derive.py | from-stage regex narrowed | rw-m2-09 | RowsPinTest#derivation_reproducesTheFiles |
| mut-rw-10 | derive.py | keys-comment restatement removed | rw-m2-10 | RowsPinTest#derivation_reproducesTheFiles |
| mut-rw-11 | entry-points.rows | `hosts:` data line edited | rw-m2-11 | RowsPinTest#derivation_reproducesTheFiles, #entryPointsRows_isTheFrozenCopyWithoutFirstActsAndFromStage, #theDerivedRows_areTheFrozenRowsMinusTheTenIds |
| mut-rw-12 | hosts.map | file re-added | rw-m2-12 | RowsDroppedTest#hostStepsRows_andHostsMap_areGone |
| mut-rw-13 | host-steps.rows | file re-added | rw-m2-13 | RowsDroppedTest#hostStepsRows_andHostsMap_areGone |

Control (unmutated 344c7c268): rw-ctl2, Rows* 73 run (RowsDroppedTest 4, RowsLintTest 62, RowsPinTest 7), 0 bad; wait-rc=19 only because the IT filter matched nothing (lead ruling: valid control).
Red-first: rw-red2 (9544c717d) RowsDroppedTest 4/4 red. Green: rw-g3 (344c7c268) 1984 run 0 bad.
Note: the mutants were cut before ffaf97551 (RowsPinTest launches derive.py through HermeticProcess.builder); that commit changes no mutated line.

Round 2 (C-V224-R1): mut-rw-03 (map blocks vs HOSTS inverted) mutated lint code that 3dbe5f580 deleted with the `map:` lines (G2 reversed): its site is gone and its killer `RowsLintTest#aMissingMapBlock_isRed` went with it. The other 12 rows still describe live code (killer names as of 344c7c268; RowsLintTest's dropped-id tests moved to RowsDroppedTest in cce273e72). The Round 2 mutants (s58/v224-mutants.json, 14) are tallied in the PR body, not here.
