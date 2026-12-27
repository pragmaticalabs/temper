package org.pragmatica.temper.v2.temperd.agents;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.pragmatica.temper.v2.temperd.rows.Sha256;


/// The archive of a record in the tests (delta-log-laneclose 1.1): an uncompressed ustar tar of `log` and the report XML, built here the
/// way the agent's seal builds it (RP-A), so the controller's reader is checked against another writer.
public final class TestArchive {
    public static final String LOG = "line one\nline two\n";
    public static final String REPORT = "<testsuite/>";

    private TestArchive() {}

    /// An uncompressed ustar tar of the named members, in order.
    public static byte[] tar(Map<String, byte[]> members) {
        return tarOf(List.copyOf(members.entrySet()));
    }

    /// An uncompressed ustar tar of the members in order, a name allowed to repeat (a map cannot say it twice).
    public static byte[] tarOf(List<Map.Entry<String, byte[]>> members) {
        var out = new ByteArrayOutputStream();

        members.forEach(entry -> member(out, entry.getKey(), entry.getValue()));
        out.writeBytes(new byte[1024]);
        return out.toByteArray();
    }

    private static void member(ByteArrayOutputStream out, String name, byte[] bytes) {
        var header = new byte[512];

        put(header, 0, name);
        put(header, 100, "0000644");
        put(header, 108, "0000000");
        put(header, 116, "0000000");
        put(header, 124, String.format("%011o", bytes.length));
        put(header, 136, "00000000000");
        header[156] = '0';
        put(header, 257, "ustar");
        put(header, 263, "00");
        Arrays.fill(header, 148, 156, (byte) ' ');
        var sum = 0;

        for (var value : header) {
            sum += value & 0xff;
        }
        put(header, 148, String.format("%06o", sum));
        header[154] = 0;
        header[155] = ' ';
        out.writeBytes(header);
        out.writeBytes(bytes);
        out.writeBytes(new byte[(512 - bytes.length % 512) % 512]);
    }

    private static void put(byte[] header, int at, String text) {
        var bytes = text.getBytes(StandardCharsets.US_ASCII);

        System.arraycopy(bytes, 0, header, at, bytes.length);
    }

    public static byte[] archiveOf(String log) {
        var members = new LinkedHashMap<String, byte[]>();

        members.put("log", log.getBytes(StandardCharsets.UTF_8));
        members.put("report.xml", REPORT.getBytes(StandardCharsets.UTF_8));
        return tar(members);
    }

    public static byte[] archive() {
        return archiveOf(LOG);
    }

    public static String sha256(byte[] bytes) {
        return Sha256.hex(bytes).unwrap();
    }

}
