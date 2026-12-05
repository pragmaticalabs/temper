package org.pragmatica.temper.v2.agent.book;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.protocol.check.Components;


/// Which unit the agent started for a ticket: its name, the `FragmentPath` of its transient unit file and its `InvocationID`, all
/// read from the one `show` taken right after the start and recorded in `unit.json`. A unit of the same name with another
/// `FragmentPath` or `InvocationID` is another unit (another v2 job, a later run), and no stop touches it. Every way in is
/// checked by the type itself: a blank part is refused, so an identity that proves nothing cannot exist.
public record UnitIdentity(String name, String fragmentPath, String invocationId) {
    private static final Fn1<Cause, String> NOT_AN_IDENTITY = Causes.forOneValue("A unit identity needs a name, a FragmentPath and an InvocationID, not %s");

    public UnitIdentity(String name, String fragmentPath, String invocationId) {
        this.name = present(name).unwrap();
        this.fragmentPath = present(fragmentPath).unwrap();
        this.invocationId = present(invocationId).unwrap();
        Components.nonNull(this);
    }

    public static Result<UnitIdentity> unitIdentity(String name, String fragmentPath, String invocationId) {
        return Result.all(present(name), present(fragmentPath), present(invocationId)).map(UnitIdentity::new);
    }

    private static Result<String> present(String part) {
        return Verify.ensure(part, Verify.Is::present, NOT_AN_IDENTITY);
    }
}
