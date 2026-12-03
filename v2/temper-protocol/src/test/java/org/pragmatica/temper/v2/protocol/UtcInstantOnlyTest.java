package org.pragmatica.temper.v2.protocol;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.record.TicketRecord;
import org.pragmatica.temper.v2.protocol.time.UtcInstant;
import org.pragmatica.temper.v2.protocol.wait.WaitEnd;
import org.pragmatica.temper.v2.protocol.wait.WaitOutcome;
import org.pragmatica.temper.v2.protocol.wait.WaitResult;
import org.pragmatica.temper.v2.protocol.wait.WaitSubject;

import static org.assertj.core.api.Assertions.assertThat;

/// A1 L1: every record component of a time type is UtcInstant (or Option of it), and every serialized time is a full UTC
/// instant `^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(\.\d+)?Z$` -- never `HH:mm`.
class UtcInstantOnlyTest {
    private static final Pattern WIRE_TIME = Pattern.compile("^\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\d(\\.\\d+)?Z$");
    private static final Pattern TIME_FIELD = Pattern.compile("\"((?:[a-z_]+_)?at)\":(\"[^\"]*\"|null)");
    private static final List<Class<?>> RECORDS = List.of(TicketRecord.class, WaitResult.class, WaitSubject.class, AdminAct.class, AnswerBody.Offer.class);

    private static boolean timeNamed(String component) {
        return component.endsWith("At") || component.equals("at");
    }

    private static Type timeType(Type type) {
        return type instanceof ParameterizedType parameterized && parameterized.getRawType() == Option.class
               ? parameterized.getActualTypeArguments()[0]
               : type;
    }

    @Test
    void everyTimeNamedComponent_isUtcInstant() {
        var seen = 0;
        for (var type : RECORDS) {
            for (var component : type.getRecordComponents()) {
                if (timeNamed(component.getName())) {
                    assertThat(timeType(component.getGenericType())).as(type.getSimpleName() + "." + component.getName()).isEqualTo(UtcInstant.class);
                    seen++;
                }
            }
        }
        assertThat(seen).isGreaterThanOrEqualTo(10);
    }

    @Test
    void noRecordComponent_isAJavaTimeOfDayOrDate() {
        for (var type : RECORDS) {
            for (var component : type.getRecordComponents()) {
                assertThat(timeType(component.getGenericType()).getTypeName()).as(type.getSimpleName() + "." + component.getName())
                                                                              .doesNotStartWith("java.time");
            }
        }
    }

    @Test
    void everySerializedTime_isAFullUtcInstant() {
        var mapper = ProtocolJson.mapper();
        var wait = WaitResult.waitResult(WaitEnd.ALL_TERMINAL,
                                         List.of(Subjects.terminal("pr:1", WaitOutcome.OK)),
                                         List.of(),
                                         Subjects.ENDED,
                                         Subjects.READ)
                             .unwrap();
        var act = AdminAct.adminAct(Rec.T, "v", "t", "k", "ours").unwrap();
        var ticket = Rec.rec().build();
        var seen = 0;
        for (var json : List.of(mapper.writeAsString(wait).unwrap(), mapper.writeAsString(act).unwrap(), mapper.writeAsString(ticket).unwrap())) {
            var matcher = TIME_FIELD.matcher(json);
            while (matcher.find()) {
                if (!matcher.group(2).equals("null")) {
                    assertThat(matcher.group(2).replace("\"", "")).as(matcher.group(1)).matches(WIRE_TIME);
                    seen++;
                }
            }
        }
        assertThat(seen).isGreaterThanOrEqualTo(10);
    }

    @Test
    void theOneReader_refusesTimeOfDayAndOffsets() {
        assertThat(UtcInstant.utcInstant("22:10").isFailure()).isTrue();
        assertThat(UtcInstant.utcInstant("2026-12-01T22:10Z").isFailure()).isTrue();
        assertThat(UtcInstant.utcInstant("2026-12-01T22:10:05+01:00").isFailure()).isTrue();
        assertThat(UtcInstant.utcInstant("2026-12-01T22:10:05Z").unwrap().text()).isEqualTo("2026-12-01T22:10:05Z");
        assertThat(UtcInstant.utcInstant("2026-12-01T22:10:05.250Z").isSuccess()).isTrue();
    }

    /// ui_noz: the reader insists on the `Z`; an instant with no zone is not UTC.
    @Test
    void aTextWithoutTheZone_isRefused() {
        assertThat(UtcInstant.utcInstant("2026-12-03T10:00:00").isFailure()).isTrue();
        assertThat(UtcInstant.utcInstant("2026-12-03T10:00:00z").isFailure()).isTrue();
    }

    /// ui_noz is unobservable by accept/refuse alone: the JDK's `Instant.parse` also demands a zone, so the pattern's `Z` is
    /// a second line of defence. What only the pattern gives is the type's own typed refusal; without it the failure is the
    /// JDK's parse exception text.
    @Test
    void aTextWithoutTheZone_isRefusedByTheTypesOwnCheck() {
        var cause = UtcInstant.utcInstant("2026-12-03T10:00:00").fold(failure -> failure.message(), built -> "BUILT");
        assertThat(cause).startsWith("Not an RFC 3339 UTC instant with seconds");
    }

    /// ui_before: the order of two instants is the order of time.
    @Test
    void isBefore_isTheOrderOfTime() {
        var early = UtcInstant.utcInstant("2026-12-03T10:00:00Z").unwrap();
        var late = UtcInstant.utcInstant("2026-12-03T10:00:01Z").unwrap();

        assertThat(early.isBefore(late)).isTrue();
        assertThat(late.isBefore(early)).isFalse();
        assertThat(early.isBefore(early)).isFalse();
    }

    /// L2: the writer's text is always the reader's input: no path builds an instant whose text the one reader refuses (a year
    /// past 9999 or before 0 writes `+10000-01-01T...`).
    @Test
    void noPathBuildsAnInstant_whoseTextTheReaderRefuses() {
        var instants = List.of(Instant.parse("+10000-01-01T00:00:00Z"), Instant.parse("-0001-12-31T23:59:59Z"), Instant.MAX, Instant.MIN);
        var attempted = 0;

        for (var instant : instants) {
            for (var attempt : List.of(Probe.factory(UtcInstant.class, "utcInstant", instant), Probe.canonical(UtcInstant.class, instant))) {
                if (attempt.outcome() == Probe.Outcome.BUILT) {
                    var written = ((UtcInstant) attempt.value()).text();
                    assertThat(UtcInstant.utcInstant(written).unwrap()).as("text " + written).isEqualTo(attempt.value());
                }
                attempted++;
            }
        }
        assertThat(attempted).isEqualTo(8);
    }
}
