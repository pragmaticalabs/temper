package org.pragmatica.temper.v2.arch;

import java.util.Objects;

import org.pragmatica.json.JsonMapper;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

/// The control of the codec criterion of `AgentWiring` (C-SSTART-REFLECT): a record that the one JSON codec decodes is built by reflection,
/// which a static call graph cannot see, so its canonical constructor is reached when its class literal is passed to a REACHED codec call.
/// The root reaches one decode (`Decoded`), leaves one decode call unreached (`Orphan.decode`, so `Hidden` stays unreached), and passes a
/// class literal to a call that is no codec call (`Plain` stays unreached), and names `Bystander` in the very unit that decodes `Decoded`.
public final class CodecFixture {
    static final JsonMapper MAPPER = ProtocolJson.mapper();

    private CodecFixture() {}

    public interface Root {
        static Object main() {
            return Reader.decode("{}") + Objects.requireNonNull(Plain.class).getName();
        }
    }

    public interface Reader {
        static Object decode(String text) {
            var named = Bystander.class.getName();

            return named + MAPPER.readString(text, Decoded.class);
        }
    }

    public interface Orphan {
        static Object decode(String text) {
            return MAPPER.readString(text, Hidden.class);
        }
    }

    public record Decoded(long b) {}

    public record Hidden(long b) {}

    public record Plain(long b) {}

    /// Named by a class literal in the unit of a reached decode, but passed to no codec call: stays unreached (C-V234-R1 item 2).
    public record Bystander(long b) {}
}
