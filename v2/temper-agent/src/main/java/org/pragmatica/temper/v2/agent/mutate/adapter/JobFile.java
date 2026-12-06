package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.util.List;

import org.pragmatica.temper.v2.protocol.check.Components;


/// The one input of `temper-mutate`, a JSON file the unit's script is handed: the workspace, the directory the rows are sealed in,
/// the unit's delegated cgroup directory, the budget `b` and the driver's need `D` (bytes), the spec's `pl`, the Maven argv of every
/// build, the `mutants.json` and the sha256 it was submitted with (G1), and the build log. Marked guess: the unit's script (`job.sh`,
/// not in this repository) writes it; the Spec fields it comes from are the protocol's.
public record JobFile(String workspace,
                      String rows,
                      String cgroup,
                      long budget,
                      long driverNeed,
                      String pl,
                      List<String> argv,
                      String mutants,
                      String mutantsSha256,
                      String log) {
    public JobFile(String workspace,
                   String rows,
                   String cgroup,
                   long budget,
                   long driverNeed,
                   String pl,
                   List<String> argv,
                   String mutants,
                   String mutantsSha256,
                   String log) {
        this.workspace = workspace;
        this.rows = rows;
        this.cgroup = cgroup;
        this.budget = budget;
        this.driverNeed = driverNeed;
        this.pl = pl;
        this.argv = List.copyOf(argv);
        this.mutants = mutants;
        this.mutantsSha256 = mutantsSha256;
        this.log = log;
        Components.nonNull(this);
    }
}
