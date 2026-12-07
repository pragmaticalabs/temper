package org.pragmatica.temper.v2.ops.gate;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// C-REQUIRED-HOST (CTO): `ops/v2/gate/rows/required-host.tsv` registers the REQUIRED host items that are not agent seam methods (programs,
/// directories, provisioning a later package ships); `pending-seams.tsv` stays methods only. The rehearsal refuses while either holds a row. No
/// rehearsal check exists in code yet (the U5 rehearsal is described in `pending-seams.tsv` and ratcheted by `v2/arch-tests` for methods only), so
/// this pins the file's format and that a shipped item's row is gone; the check that reads it lands with the rehearsal. A row leaves only in the PR that ships its item.
///
/// Mutations: the header changed or dropped; a row with two or four fields; a duplicate item; the oomd-dropins row put back (a shipped item) or the program removed while the C7 acts still run it.
class RowsRequiredHostTest {
    static final String FILE = "required-host.tsv";

    /// The header, verbatim from the CTO ruling (the same four lines in every package that carries the file).
    static final List<String> HEADER = List.of("# The register of REQUIRED host items that are not agent seam methods (C-REQUIRED-HOST): programs, directories and provisioning a later",
                                               "# package ships. pending-seams.tsv holds agent seam methods only. The rehearsal refuses while this file or pending-seams.tsv holds a row.",
                                               "# A row leaves only in the PR that ships its item.",
                                               "# Columns (tab-separated): item | owner | what refuses meanwhile");

    private static List<String> lines() {
        return GateData.read(FILE).lines().toList();
    }

    private static List<String[]> rows() {
        return lines().stream().filter(l -> !l.startsWith("#")).map(l -> l.split("\t", -1)).toList();
    }

    @Test
    void theFileStartsWithTheFourHeaderLinesVerbatim() {
        assertThat(lines().subList(0, 4)).containsExactlyElementsOf(HEADER);
        assertThat(GateData.read(FILE)).endsWith("\n");
    }

    @Test
    void everyRowIsThreeNonBlankTabSeparatedFields_andNoItemTwice() {
        assertThat(lines().stream().filter(l -> l.isBlank())).as("no blank line").isEmpty();
        assertThat(rows()).isNotEmpty().allSatisfy(f -> {
            assertThat(f).hasSize(3);
            assertThat(f).allSatisfy(x -> assertThat(x).isNotBlank().isEqualTo(x.strip()));
        });
        assertThat(rows().stream().map(f -> f[0]).toList()).doesNotHaveDuplicates();
    }

    /// oomd-dropins shipped (C-OOMD-PLAN): the program exists in the tree, so its register row left in the PR that ships it (the ratchet rule), and
    /// the C7 acts still name it.
    @Test
    void oomdDropinsLeftTheRegister_theProgramExists_andTheC7ActsStillNameIt() {
        assertThat(rows().stream().map(f -> f[0])).as("<<the shipping PR deleted the row>>").doesNotContain("oomd-dropins");
        assertThat(java.nio.file.Files.isExecutable(java.nio.file.Path.of("..", "..", "ops", "v2", "provision", "oomd-dropins"))).as("<<the program is in the tree>>").isTrue();
        assertThat(GateData.read("host-gates.rows")).contains("/usr/local/lib/temper-v2/provision/oomd-dropins on |", "/usr/local/lib/temper-v2/provision/oomd-dropins off |");
    }
}
