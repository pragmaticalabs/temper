package org.pragmatica.temper.v2.agent.unit;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.agent.book.UnitIdentities;
import org.pragmatica.temper.v2.agent.book.UnitIdentity;
import org.pragmatica.temper.v2.agent.book.UnitStop;
import org.pragmatica.temper.v2.agent.seam.CommandRunner;
import org.pragmatica.temper.v2.protocol.check.Components;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Offer;


/// STUB (red commit): the real start lands with the fix.
public record UnitStarter(CommandRunner runner, UnitArgv argv, UnitIdentities identities, UnitStop stop) {
    public UnitStarter(CommandRunner runner, UnitArgv argv, UnitIdentities identities, UnitStop stop) {
        this.runner = runner;
        this.argv = argv;
        this.identities = identities;
        this.stop = stop;
        Components.nonNull(this);
    }

    public static UnitStarter unitStarter(CommandRunner runner,
                                          UnitArgv argv,
                                          UnitIdentities identities,
                                          UnitStop stop) {
        return new UnitStarter(runner, argv, identities, stop);
    }

    public Result<UnitIdentity> start(Offer offer) {
        return UnitError.NotStarted.notStarted("stub").result();
    }
}
