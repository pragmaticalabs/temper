package org.pragmatica.temper.v2.agent.drift;

import java.util.List;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.memory.Cgroups;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.agent.seam.HostPath;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;


/// D676-677: the kernel's `memory.max` of the three slices, `vm.min_free_kbytes` and `watermark_scale_factor` against the
/// terms. A value that cannot be read (`max`, a missing file) fails the read.
sealed interface SliceReads {
    static Result<List<String>> differences(HostFiles files, DriftTerms terms) {
        var cgroups = Cgroups.cgroups(files);

        return Result.allOf(List.of(cap(cgroups, Cgroups.QUEUE, terms.queueMax()),
                                    cap(cgroups, Cgroups.LOGIN, terms.loginMax()),
                                    cap(cgroups, Cgroups.STANDING, terms.standingMax()),
                                    vm(files, HostPath.VM_MIN_FREE_KBYTES, "min_free_kbytes", terms.minFreeKbytes()),
                                    vm(files,
                                       HostPath.VM_WATERMARK_SCALE_FACTOR,
                                       "watermark_scale_factor",
                                       terms.watermarkScaleFactor()))).map(Differences::flatten);
    }

    private static Result<List<String>> cap(Cgroups cgroups, String cgroup, long expected) {
        return cgroups.memoryMax(cgroup)
                      .map(actual -> Differences.unless(actual == expected,
                                                        cgroup
                                                       + " memory.max is " + actual
                                                       + ", the terms say " + expected));
    }

    private static Result<List<String>> vm(HostFiles files, HostPath path, String name, long expected) {
        return HostText.read(files, path)
                       .flatMap(HostTable::number)
                       .map(actual -> Differences.unless(actual == expected,
                                                         name + " is " + actual + ", the terms say " + expected));
    }

    record unused() implements SliceReads {}
}
