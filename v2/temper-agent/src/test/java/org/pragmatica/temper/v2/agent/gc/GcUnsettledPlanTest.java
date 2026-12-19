package org.pragmatica.temper.v2.agent.gc;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;

import static org.assertj.core.api.Assertions.assertThat;
import static org.pragmatica.temper.v2.agent.gc.GcFixture.ACK;
import static org.pragmatica.temper.v2.agent.gc.GcFixture.KEEP;

/// #258, C-V2-GC-LIMITS: a ticket that never settled is collected whole [GcPlan#TICKET_LIFE] after it was born, not before and not never; a sealed record the controller never stored is alarmed `upload-overdue` after
/// [GcPlan#T_UPLOAD] and `result-lost` at the collection, in that order, and the ticket is not collected before the second. (Replaces `GcNeverTouchesUnackedTest`, which pinned "kept for ever".)
class GcUnsettledPlanTest {
    private static final GcTicket NEVER_STORED = GcFixture.unsettled("t1", Option.some(ACK.plusSeconds(10)));
    private static final List<GcTicket> ALL = List.of(NEVER_STORED);

    @Test
    void anUnsettledTicketIsCollectedWholeAtItsLifeAndNotASecondBefore() {
        assertThat(GcPlan.plan(ACK.plus(GcPlan.TICKET_LIFE).minusSeconds(1), KEEP, ALL)).isEmpty();
        assertThat(GcPlan.plan(ACK.plus(GcPlan.TICKET_LIFE), KEEP, ALL)).containsExactly(new GcTarget.Output("t1"), new GcTarget.JobDir("t1"), new GcTarget.Workspace("t1"), new GcTarget.TicketDir("t1"));
    }

    @Test
    void anUnsettledTicketsWorkspaceDoesNotGoAtTheAcknowledgedKeep() {
        assertThat(GcPlan.plan(ACK.plus(KEEP).plusSeconds(1), KEEP, ALL)).isEmpty();
    }

    @Test
    void aNeverStoredRecordIsAlarmedOverdueAtTUploadAfterItWasSealedAndNotBefore() {
        var sealed = ACK.plusSeconds(10);

        assertThat(GcPlan.alarms(sealed.plus(GcPlan.T_UPLOAD).minusSeconds(1), ALL)).isEmpty();
        assertThat(GcPlan.alarms(sealed.plus(GcPlan.T_UPLOAD), ALL)).containsExactly(GcAlarm.gcAlarm(GcAlarm.Kind.UPLOAD_OVERDUE, "t1"));
    }

    @Test
    void anUploadThatAlwaysFailsGetsBothAlarmsInOrderAndIsNotCollectedBeforeTheSecond() {
        var overdue = ACK.plus(GcPlan.T_UPLOAD).plusSeconds(10);
        var lost = ACK.plus(GcPlan.TICKET_LIFE);

        assertThat(GcPlan.alarms(overdue, ALL)).extracting(GcAlarm::kind).containsExactly(GcAlarm.Kind.UPLOAD_OVERDUE);
        assertThat(GcPlan.plan(overdue, KEEP, ALL)).as("collected before L_gc").isEmpty();
        assertThat(GcPlan.alarms(lost.minusSeconds(1), ALL)).extracting(GcAlarm::kind).containsExactly(GcAlarm.Kind.UPLOAD_OVERDUE);
        assertThat(GcPlan.plan(lost.minusSeconds(1), KEEP, ALL)).as("collected before L_gc").isEmpty();
        assertThat(GcPlan.alarms(lost, ALL)).extracting(GcAlarm::kind).containsExactly(GcAlarm.Kind.UPLOAD_OVERDUE, GcAlarm.Kind.RESULT_LOST);
        assertThat(GcPlan.plan(lost, KEEP, ALL)).as("collected at L_gc: out, job dir, workspace, ticket dir").hasSize(4);
    }

    @Test
    void aTicketWhoseRecordIsStoredOrNeverSealedHasNoAlarmAtAnyAge() {
        var tickets = List.of(GcFixture.unsettled("stored-or-unsealed", Option.none()), GcFixture.acked("acked"));

        assertThat(GcPlan.alarms(ACK.plus(Duration.ofDays(3650)), tickets)).isEmpty();
    }
}
