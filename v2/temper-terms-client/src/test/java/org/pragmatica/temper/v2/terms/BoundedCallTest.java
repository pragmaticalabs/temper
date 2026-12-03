package org.pragmatica.temper.v2.terms;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/// C-T1-BOUND: a TermsClient call ends within a stated bound, and a call past it is a failure the caller reads as
/// Unreadable. Failure input: a temper-terms that never exits. The bound is injected, so the test does not wait the
/// production bound.
class BoundedCallTest {
    private static final Duration BOUND = Duration.ofMillis(500);
    private static final Duration SLACK = Duration.ofSeconds(5);
    /// The healthy case never meets its bound: the program answers at once, so this only has to exceed any scheduling stall.
    private static final Duration HEALTHY_BOUND = Duration.ofMinutes(1);

    private final FakeTerms fake = FakeTerms.shared();

    /// Whatever a failing run left alive is killed here, so a red run does not leave a sleeper behind.
    @AfterEach
    void killLeftovers() {
        try {
            fake.hangingPids().forEach(pid -> ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly));
        } catch (RuntimeException noRunRecorded) {
            // no hanging run happened in this test
        }
    }

    @Test
    void aProgramThatNeverExits_failsWithinTheBound_namingTheCommand() {
        fake.hangs();

        var client = TermsClient.termsClient(fake.program(), Runner.bounded(BOUND));
        var started = System.nanoTime();
        Result<Bytes> result = assertTimeoutPreemptively(SLACK.plus(BOUND), client::memtotal);
        var elapsed = Duration.ofNanos(System.nanoTime() - started);

        assertThat(elapsed).isLessThan(BOUND.plus(SLACK));
        result.onSuccess(value -> fail("a value from a program that never exited: " + value))
              .onFailure(cause -> assertThat(cause).isInstanceOf(TermsError.TimedOut.class));
        result.onFailure(cause -> assertThat(cause.message()).contains("get memtotal").contains("500"));
    }

    @Test
    void theProgramAndItsChildAreGoneAfterTheCall() throws InterruptedException {
        fake.hangs();

        var client = TermsClient.termsClient(fake.program(), Runner.bounded(BOUND));

        assertTimeoutPreemptively(SLACK.plus(BOUND), client::check);
        assertThat(awaitGone(fake.hangingPids())).as("pids still alive: %s", fake.hangingPids()).isTrue();
    }

    @Test
    void aProgramThatAnswersInTime_isNotAffectedByTheBound() {
        fake.behaves(0, "7\n");

        TermsClient.termsClient(fake.program(), Runner.bounded(HEALTHY_BOUND)).memtotal()
                   .onFailure(cause -> fail(cause.message()))
                   .onSuccess(bytes -> assertThat(bytes).isEqualTo(new Bytes(7)));
    }

    private static boolean awaitGone(List<Long> pids) throws InterruptedException {
        var deadline = System.nanoTime() + SLACK.toNanos();

        while (System.nanoTime() < deadline) {
            if (pids.stream().noneMatch(pid -> ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false))) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }
}
