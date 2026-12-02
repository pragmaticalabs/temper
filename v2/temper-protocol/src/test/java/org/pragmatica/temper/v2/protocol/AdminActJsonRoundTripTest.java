package org.pragmatica.temper.v2.protocol;

import org.junit.jupiter.api.Test;
import org.pragmatica.temper.v2.protocol.admin.AdminAct;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

import static org.assertj.core.api.Assertions.assertThat;

/// §3.2: an admin_acts row is `{at, verb, target, key, cause}`; `cause` is required and one of ours, product, service.
class AdminActJsonRoundTripTest {
    private static final org.pragmatica.json.JsonMapper MAPPER = ProtocolJson.mapper();

    @Test
    void roundTrip_isTheSameValue() {
        var act = AdminAct.adminAct(Rec.T, "host drain", "cloudbb-9", "terra-key-1", "service").unwrap();
        var json = MAPPER.writeAsString(act).unwrap();

        assertThat(json).isEqualTo("{\"at\":\"2026-12-02T10:00:00Z\",\"verb\":\"host drain\",\"target\":\"cloudbb-9\",\"key\":\"terra-key-1\",\"cause\":\"service\"}");
        assertThat(MAPPER.readString(json, AdminAct.class).unwrap()).isEqualTo(act);
    }

    @Test
    void aCallWithoutAKnownCause_isRefused() {
        assertThat(AdminAct.adminAct(Rec.T, "host drain", "cloudbb-9", "k", "").isFailure()).isTrue();
        assertThat(AdminAct.adminAct(Rec.T, "host drain", "cloudbb-9", "k", "whim").isFailure()).isTrue();
    }

    @Test
    void aReadWithAnUnknownCause_fails() {
        var json = "{\"at\":\"2026-12-02T10:00:00Z\",\"verb\":\"v\",\"target\":\"t\",\"key\":\"k\",\"cause\":\"whim\"}";

        assertThat(MAPPER.readString(json, AdminAct.class).isFailure()).isTrue();
    }
}
