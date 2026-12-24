package org.pragmatica.temper.v2.controller;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.controller.ControllerError.OverbookOutOfRange;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;


/// O-1224: how far a host's bookings may pass `H` (`percent` of `H`) and how many jobs it then takes. The two are one value: a host has both or neither.
/// The controller states the percent in every answer; the agent, which reads the memory that is really free, turns it into the `free` it reports.
public record Overbook(int percent, int jobs) {
    public static final int MIN_JOBS = 1;
    public static final int MAX_JOBS = 12;
    /// The least `H_nominal` that may be overbooked. It keeps the owner's shared machine (11 GiB for jobs) out by its size, not by its name.
    static final long FLOOR = 20L<< 30;

    /// The pair from two numbers, however wide they were written: out of bounds is a cause that names both.
    public static Result<Overbook> overbook(long percent, long jobs) {
        return within(percent, AnswerBody.MIN_OVERBOOK, AnswerBody.MAX_OVERBOOK) && within(jobs, MIN_JOBS, MAX_JOBS)
               ? Result.success(new Overbook((int) percent, (int) jobs))
               : OverbookOutOfRange.overbookOutOfRange(percent, jobs).result();
    }

    private static boolean within(long value, long least, long most) {
        return value >= least && value <= most;
    }
}
