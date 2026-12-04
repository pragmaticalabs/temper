package org.pragmatica.temper.v2.agent.adapter;

import java.util.List;
import java.util.function.Consumer;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.TicketStore;
import org.pragmatica.temper.v2.agent.entry.PollSource;
import org.pragmatica.temper.v2.agent.entry.Unwired;
import org.pragmatica.temper.v2.agent.guard.Alarm;
import org.pragmatica.temper.v2.agent.seam.DiskProbe;
import org.pragmatica.temper.v2.agent.seam.HostFiles;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.pragmatica.lang.Result.success;


/// STUB (red commit): reports an idle agent.
public record HostPollSource(HostFiles files,
                             TicketStore tickets,
                             String agentCgroup,
                             DiskProbe disk,
                             TermsSource terms,
                             Refusals refusals,
                             Consumer<Alarm> alarms) implements PollSource {
    public static HostPollSource hostPollSource(HostFiles files,
                                                TicketStore tickets,
                                                String agentCgroup,
                                                DiskProbe disk,
                                                TermsSource terms,
                                                Refusals refusals,
                                                Consumer<Alarm> alarms) {
        return new HostPollSource(files, tickets, agentCgroup, disk, terms, refusals, alarms);
    }

    @Override
    public Result<PollBody> snapshot(long epoch) {
        return success(new PollBody(epoch, Unwired.AGENT_VERSION, Unwired.TERMS, 0, 0, 0, 0, 0,
                                    PollBody.Partitions.partitions(0, 0, 0), List.of(), List.of(), List.of(), List.of(),
                                    List.of(), List.of()));
    }
}
