package org.pragmatica.temper.v2.agent.entry;

import org.pragmatica.lang.Option;


/// Whether an answer counts (design 5.1 IB1: an answer whose `epoch` is not the agent's own is ignored, except `410`). The
/// answer carries an epoch only on the first poll or a readmit, so an absent one is the agent's own, once it owns one. MARKED
/// GUESS: an agent that owns none (`0`, never admitted, or told `410`) adopts the epoch an answer carries and ignores an answer
/// that carries none; an agent that owns one ignores an answer carrying another.
sealed interface EpochRule {
    record Ignored() implements EpochRule {}

    record Current(long epoch) implements EpochRule {}

    record Adopted(long epoch) implements EpochRule {}

    static EpochRule ignored() {
        return new Ignored();
    }

    static EpochRule current(long epoch) {
        return new Current(epoch);
    }

    static EpochRule adopted(long epoch) {
        return new Adopted(epoch);
    }

    static EpochRule decide(long owned, Option<Long> answered) {
        return owned == 0
               ? answered.map(EpochRule::adopted)
                         .or(ignored())
               : answered.filter(epoch -> epoch != owned)
                         .map(other -> ignored())
                         .or(current(owned));
    }
}
