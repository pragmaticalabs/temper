package org.pragmatica.temper.v2.temperd.agents;

import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.pragmatica.aether.resource.db.SqlConnector;
import org.pragmatica.lang.Promise;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.temper.v2.controller.HostState;
import org.pragmatica.temper.v2.temperd.agents.AgentError.BadEnrolment;
import org.pragmatica.temper.v2.temperd.agents.AgentError.CodeRefused;
import org.pragmatica.temper.v2.temperd.agents.AgentError.RetiredHost;
import org.pragmatica.temper.v2.temperd.agents.AgentError.UnknownKey;
import org.pragmatica.temper.v2.temperd.agents.Agents.EnrolRequest;
import org.pragmatica.temper.v2.temperd.rows.HostCredential;
import org.pragmatica.temper.v2.temperd.rows.HostKeys;


/// Who may use the agent routes: the holder of a key in `host_keys` whose host is not retired. The key is read for every request, before
/// anything else is read or written, so a revoked key is refused from the next request on, with no restart. The read is not repeated under the
/// host's row lock: a poll checked just before a retire AND a readmit both commit can still register that one poll; the next is refused.
sealed interface HostAccess {
    /// The enrol route takes no key, so its body is bounded here before it is parsed; a real one is under 300 characters.
    int MAX_ENROLMENT = 1024;
    Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");

    /// The wire body of an enrolment. The builder makes its key and sends only the hash, so the key never travels in an enrolment.
    record EnrolBody(String code, String keySha256) {
        static EnrolBody enrolBody(String code, String keySha256) {
            return new EnrolBody(code, keySha256);
        }
    }

    record Enrolment(HostCredential code, String keySha256) {
        static Enrolment enrolment(HostCredential code, String keySha256) {
            return new Enrolment(code, keySha256);
        }
    }

    static <T> Promise<T> checked(SqlConnector connector, String host, String key, Supplier<Promise<T>> operation) {
        return HostKeys.state(connector, host, key)
                       .flatMap(found -> found.async(UnknownKey.unknownKey()))
                       .flatMap(state -> standing(state).async())
                       .flatMap(_ -> operation.get());
    }

    private static Result<Unit> standing(String state) {
        return HostState.RETIRED.name().equals(state)
               ? RetiredHost.retiredHost().result()
               : Result.unitResult();
    }

    static Promise<Unit> enrol(SqlConnector connector, EnrolRequest request) {
        return parsed(request).async()
                     .flatMap(enrolment -> HostKeys.enrol(connector,
                                                          enrolment.code(),
                                                          enrolment.keySha256()))
                     .flatMap(HostAccess::spent);
    }

    private static Promise<Unit> spent(boolean enrolled) {
        return enrolled
               ? Promise.unitPromise()
               : CodeRefused.codeRefused().promise();
    }

    private static Result<Enrolment> parsed(EnrolRequest request) {
        return Verify.ensure(request.body(),
                             body -> body.length() <= MAX_ENROLMENT,
                             BadEnrolment.badEnrolment())
                     .flatMap(text -> Wire.MAPPER.readString(text, EnrolBody.class))
                     .flatMap(body -> Result.all(HostCredential.hostCredential(body.code()),
                                                 hash(body.keySha256()))
                                            .map(Enrolment::enrolment))
                     .mapError(_ -> BadEnrolment.badEnrolment());
    }

    private static Result<String> hash(String raw) {
        return Verify.ensure(raw,
                             Verify.Is::present,
                             BadEnrolment.badEnrolment())
                     .flatMap(text -> Verify.ensure(text,
                                                    Verify.Is::matches,
                                                    SHA256,
                                                    BadEnrolment.badEnrolment()));
    }

    record unused() implements HostAccess {}
}
