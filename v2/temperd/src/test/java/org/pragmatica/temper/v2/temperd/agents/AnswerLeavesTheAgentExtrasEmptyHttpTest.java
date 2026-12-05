package org.pragmatica.temper.v2.temperd.agents;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The contract between the controller's answer and the agent's WP9 stand-ins (C-WP9-UNWIRED): the agent carries out `revoked[]`,
/// `cancels[]` and the offers, and FAILS CLOSED on `acks[]`, `H_ctl_override`, `desired_agent` and `alarms` (`HostExtras`: a
/// statement it cannot carry out fails the poll). So this controller must leave those four empty (`PollTransaction.answer`: the
/// records upload, the admin and the alarm slices are not here yet), here and now, on the answer of a poll that holds a running unit. The day
/// one of them is stated, this test is red, and the agent's stand-in for it is replaced first.
class AnswerLeavesTheAgentExtrasEmptyHttpTest extends AgentsTestBase {
    @Test
    void poll_thatHoldsARunningUnit_statesNoAcksNoHCtlOverrideNoDesiredAgentNoAlarms() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);
        insertTicket("running-held", "RUNNING", "{\"host\":\"" + HOST_A + "\",\"epoch\":1,\"cancel_requested\":false}", 1);

        var stated = answer(post(HOST_A, RevokedFromRowHttpTest.holding(1, "running-held")));

        assertThat(stated.running()).as("the poll is a real answer: it states the running id").hasSize(1);
        assertThat(stated.acks()).as("acks[]").isEmpty();
        assertThat(stated.hCtlOverride().isPresent()).as("H_ctl_override").isFalse();
        assertThat(stated.desiredAgent().isPresent()).as("desired_agent").isFalse();
        assertThat(stated.alarms()).as("alarms").isEmpty();
    }
}
