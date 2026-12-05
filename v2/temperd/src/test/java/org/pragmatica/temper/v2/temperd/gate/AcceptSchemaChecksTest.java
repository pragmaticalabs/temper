package org.pragmatica.temper.v2.temperd.gate;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The schema is the enforcer for any writer that bypasses the route (V006): a direct INSERT of a bad sha, verdict or pr is refused by
/// the CHECK of that column (SQLSTATE 23514 naming the constraint), and a second row at one key by the UNIQUE (23505). A good insert
/// at the same shape is the control, so a refusal is the constraint's and not the statement's.
class AcceptSchemaChecksTest extends GateTestBase {
    private static String insert(long pr, String sha, String verdict) {
        return "INSERT INTO accepts(pr, sha, verdict, reviewer, report, accepted_at) VALUES (" + pr + ", '" + sha + "', '" + verdict
               + "', 'rev', 'r.md', now())";
    }

    @Test
    void aBadShaInsertedDirectly_isRefusedByTheShaCheck() throws Exception {
        assertThat(refusalOf(insert(7, SHA_A, "accept"))).as("control: a full lower-case sha").isEmpty();

        for (var bad : List.of(SHA_B.substring(0, 12), SHA_B.toUpperCase(), SHA_B + "b", SHA_B.substring(1), "xyz", "")) {
            assertThat(refusalOf(insert(8, bad, "accept"))).as("sha [%s]", bad).startsWith("23514").contains("accepts_sha_full");
        }
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
    }

    @Test
    void aBadVerdictInsertedDirectly_isRefusedByTheVerdictCheck() throws Exception {
        assertThat(refusalOf(insert(7, SHA_A, "reject"))).as("control: a known verdict").isEmpty();

        for (var bad : List.of("maybe", "ACCEPT", "Accept", "fix", "")) {
            assertThat(refusalOf(insert(8, SHA_B, bad))).as("verdict [%s]", bad).startsWith("23514").contains("accepts_verdict_known");
        }
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
    }

    @Test
    void aNonPositivePrInsertedDirectly_isRefusedByThePrCheck() throws Exception {
        for (var bad : List.of(0L, -1L)) {
            assertThat(refusalOf(insert(bad, SHA_A, "accept"))).as("pr [%s]", bad).startsWith("23514").contains("accepts_pr_positive");
        }
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("0");
    }

    @Test
    void aSecondRowAtOneKeyInsertedDirectly_isRefusedByTheUniqueKey() throws Exception {
        assertThat(refusalOf(insert(7, SHA_A, "accept"))).as("control: the first row").isEmpty();

        assertThat(refusalOf(insert(7, SHA_A, "reject"))).startsWith("23505").contains("accepts_pr_sha_key");
        assertThat(query("SELECT count(*) FROM accepts")).isEqualTo("1");
    }
}
