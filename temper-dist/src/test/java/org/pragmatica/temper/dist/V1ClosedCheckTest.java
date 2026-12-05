package org.pragmatica.temper.dist;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/// [V1ClosedCheck] over fixture transcripts (frozen/design-v2-r13j/stages/S0A.md `V1ClosedCheck`, M18 `op:v11-order`): a green transcript reads green, and each
/// rule of C-J4.3's order is broken alone by one mutation of it, which must read red naming that rule. A transcript is a fixture
/// here, never a host: the V11 run on cloudbb-10 is the owner's.
class V1ClosedCheckTest {
    private static final String MD5 = "0123456789abcdef0123456789abcdef";
    private static final String Q = "/home/aether/work/queue";

    private static String arm(String kind, String id, String word, String named, String restore, String... lines) {
        return kind + " " + id + " " + word + " " + named + "\n" + block(lines) + "restore " + id + "\n" + restore;
    }

    private static String block(String... lines) {
        var sb = new StringBuilder();

        for (var l : lines) {
            sb.append("| ").append(l).append('\n');
        }

        return sb.toString();
    }

    private static String drainArm(String id, String named, String... lines) {
        return arm("arm", id, "names", named, "", lines);
    }

    private static String census(String id, String text, String... lines) {
        var all = new java.util.ArrayList<>(List.of("lock closed", "drain.queue empty", "drain.units empty"));

        all.addAll(List.of(lines));
        return arm("carm", id, "lists", text, "", all.toArray(new String[0]));
    }

    private static final String DRAIN_ARMS = "mode drain\n"
        + drainArm("lock", "lock writable " + Q + "/waiting", "lock writable " + Q + "/waiting", "drain.queue empty", "drain.units empty")
        + drainArm("drain.queue", "drain.queue entry " + Q + "/running/probe", "lock closed", "drain.queue entry " + Q + "/running/probe", "drain.units empty")
        + drainArm("drain.units", "drain.units open /home/aether/.temper/jobs/a", "lock closed", "drain.queue empty", "drain.units open /home/aether/.temper/jobs/a")
        + drainArm("n13", "drain.queue entry " + Q + "/running/probe-d", "lock closed", "drain.queue entry " + Q + "/running/probe-d", "drain.units empty")
        + census("census-sleep", "sleep 600", "census process b/1/2/3:4 sleep 600")
        + census("census-unit", "temper-lq-probe", "census unit temper-lq-probe.service /x")
        + census("census-container", "abc123", "census container abc123 img")
        + census("census-zombie", "census-unreadable", "census-unreadable 4242");
    private static final String DRAIN_END = "clean\n" + block("lock closed", "drain.queue empty", "drain.units empty") + "census\n" + block("census process b/9/9/9:9 bash");
    private static final String CLOSED_ARMS = "mode closed\n"
        + drainArm("marker", "marker owner=aether /etc/temper/v1-closed", "marker owner=aether /etc/temper/v1-closed", "identity closed")
        + drainArm("identity-shell", "identity RED account shell /bin/bash", "marker closed", "identity RED account shell /bin/bash")
        + drainArm("identity-expire", "identity RED account expire", "marker closed", "identity RED account expire")
        + drainArm("identity-keys", "identity RED keys present /home/aether/.ssh/authorized_keys", "marker closed", "identity RED keys present /home/aether/.ssh/authorized_keys")
        + drainArm("identity-linger", "identity RED linger present", "marker closed", "identity RED linger present")
        + drainArm("identity-process", "identity RED processes with uid 1000: 1", "marker closed", "identity RED processes with uid 1000: 1", "census process b/1/2/3:4 sleep 600")
        + drainArm("identity-unit", "identity RED unit user /etc/systemd/system/x.service", "marker closed", "identity RED unit user /etc/systemd/system/x.service");
    private static final String CLOSED_END = "clean\n" + block("marker closed", "identity closed") + "census\n" + block("census process b/9/9/9:9 bash");
    private static final String GREEN = "reader-md5 " + MD5 + "\n" + DRAIN_ARMS + DRAIN_END + CLOSED_ARMS + CLOSED_END;

    private static List<String> check(String transcript) {
        return V1ClosedCheck.check(transcript, MD5);
    }

    private static String without(String text, String part) {
        assertThat(text).as("the mutation's anchor").contains(part);
        return text.replace(part, "");
    }

    @Test
    void aGreenTranscriptReadsGreen() {
        assertThat(check(GREEN)).isEmpty();
    }

    @Test
    void aReaderAtAnotherMd5IsRed() {
        assertThat(check(GREEN.replace("reader-md5 " + MD5, "reader-md5 ffffffffffffffffffffffffffffffff"))).anyMatch(f -> f.contains("is not the recorded"));
    }

    @Test
    void aTranscriptWithoutTheReaderMd5IsRed() {
        assertThat(check(without(GREEN, "reader-md5 " + MD5 + "\n"))).anyMatch(f -> f.contains("is not the recorded"));
    }

    /// M18: the closed-mode clean read taken before an identity arm.
    @Test
    void aCleanReadBeforeAnIdentityArmIsRed() {
        var moved = DRAIN_ARMS + DRAIN_END + CLOSED_ARMS.replace(drainArm("identity-unit", "identity RED unit user /etc/systemd/system/x.service", "marker closed",
                                                                          "identity RED unit user /etc/systemd/system/x.service"), "")
                    + CLOSED_END.substring(0, CLOSED_END.indexOf("census\n"))
                    + drainArm("identity-unit", "identity RED unit user /etc/systemd/system/x.service", "marker closed", "identity RED unit user /etc/systemd/system/x.service")
                    + CLOSED_END.substring(CLOSED_END.indexOf("census\n"));

        assertThat(check("reader-md5 " + MD5 + "\n" + moved)).contains("mode closed: arm identity-unit runs after the clean read (P18)");
    }

    @Test
    void aSecondCleanReadIsRed_theGateKeepsNoBaseline() {
        assertThat(check(GREEN.replace(DRAIN_END, DRAIN_END + DRAIN_END.substring(0, DRAIN_END.indexOf("census\n")))))
            .anyMatch(f -> f.startsWith("mode drain: 2 clean reads"));
    }

    @Test
    void aMissingCleanReadIsRed() {
        assertThat(check(GREEN.replace(CLOSED_END, "census\n" + block("census process b/9/9/9:9 bash")))).anyMatch(f -> f.startsWith("mode closed: 0 clean reads"));
    }

    @Test
    void aSecondCensusListingIsRed() {
        assertThat(check(GREEN + "census\n" + block("census process b/9/9/9:9 bash"))).anyMatch(f -> f.startsWith("mode closed: 2 census listings"));
    }

    @Test
    void aCensusListingBeforeTheCleanReadIsRed() {
        var swapped = DRAIN_END.substring(DRAIN_END.indexOf("census\n")) + DRAIN_END.substring(0, DRAIN_END.indexOf("census\n"));

        assertThat(check(GREEN.replace(DRAIN_END, swapped))).contains("mode drain: the census listing precedes the clean read");
    }

    @Test
    void aCleanReadThatIsNotTheClosedLinesIsRed() {
        assertThat(check(GREEN.replace("clean\n| marker closed\n| identity closed\n", "clean\n| marker closed\n| identity RED keys present x\n")))
            .anyMatch(f -> f.startsWith("mode closed: the clean read is not exactly"));
    }

    @Test
    void anArmWhoseNamedLineStaysClosedIsAnInstrumentFailure() {
        var dead = GREEN.replace("| marker owner=aether /etc/temper/v1-closed\n| identity closed\nrestore marker", "| marker closed\n| identity closed\nrestore marker");

        assertThat(check(dead)).anyMatch(f -> f.contains("arm marker: the named line") && f.contains("instrument failure"))
                               .contains("mode closed: arm marker leaves v1_closed true");
    }

    @Test
    void anArmThatNamesALineItsReadDoesNotHoldIsRed() {
        assertThat(check(GREEN.replace("arm identity-linger names identity RED linger present", "arm identity-linger names identity RED linger gone")))
            .anyMatch(f -> f.contains("arm identity-linger: the named line 'identity RED linger gone'"));
    }

    @Test
    void aMissingArmIsRed() {
        assertThat(check(without(GREEN, drainArm("n13", "drain.queue entry " + Q + "/running/probe-d", "lock closed", "drain.queue entry " + Q + "/running/probe-d", "drain.units empty"))))
            .contains("mode drain: arm n13 missing");
    }

    @Test
    void anArmWithoutItsRestoreIsRed() {
        assertThat(check(GREEN.replace("restore identity-keys\n", ""))).contains("mode closed: arm identity-keys is not restored");
    }

    @Test
    void aCensusArmThatMovesAGateLineIsRed() {
        assertThat(check(GREEN.replace("| lock closed\n| drain.queue empty\n| drain.units empty\n| census process b/1/2/3:4 sleep 600", "| lock writable x\n| drain.queue empty\n| drain.units empty\n| census process b/1/2/3:4 sleep 600")))
            .anyMatch(f -> f.startsWith("mode drain: arm census-sleep moved a gate line"));
    }

    @Test
    void aCensusArmWhoseEntryIsNotListedIsRed() {
        assertThat(check(GREEN.replace("| census-unreadable 4242", "| census process 1")))
            .anyMatch(f -> f.contains("arm census-zombie: no census line holds 'census-unreadable'"));
    }

    @Test
    void aStrayReaderLineOrAnUnknownLineIsRed() {
        assertThat(check("| lock closed\n" + GREEN)).anyMatch(f -> f.contains("a reader line outside any block"));
        assertThat(check(GREEN + "frobnicate\n")).anyMatch(f -> f.contains("unknown line 'frobnicate'"));
    }

    @Test
    void aModeThatNeverRanIsRed() {
        assertThat(check("reader-md5 " + MD5 + "\n" + DRAIN_ARMS + DRAIN_END)).contains("mode closed: absent");
    }
}
