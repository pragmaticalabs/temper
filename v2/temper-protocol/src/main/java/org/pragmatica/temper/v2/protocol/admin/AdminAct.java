package org.pragmatica.temper.v2.protocol.admin;

import org.pragmatica.lang.Result;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.check.Components;


/// One `admin_acts` row (§3.2): every admin-role call writes `{at, verb, target, key, cause}` in the transaction of its
/// effect. `key` names the Terra key used. A call whose cause is not one of the three is refused and changes nothing.
public record AdminAct(UtcInstant at, String verb, String target, String key, AdminCause cause) {
    public AdminAct(UtcInstant at, String verb, String target, String key, AdminCause cause) {
        this.at = at;
        this.verb = verb;
        this.target = target;
        this.key = key;
        this.cause = cause;
        Components.nonNull(this);
    }

    public AdminAct(UtcInstant at, String verb, String target, String key, AdminCause cause) {
        this.at = at;
        this.verb = verb;
        this.target = target;
        this.key = key;
        this.cause = cause;
        Components.nonNull(this);
    }

    public static Result<AdminAct> adminAct(UtcInstant at, String verb, String target, String key, String cause) {
        return AdminCause.adminCause(cause).map(parsed -> new AdminAct(at, verb, target, key, parsed));
    }
}
