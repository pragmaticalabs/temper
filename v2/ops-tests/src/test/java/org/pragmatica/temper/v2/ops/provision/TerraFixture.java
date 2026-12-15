package org.pragmatica.temper.v2.ops.provision;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/// A fabricated terra-<pin12>.tar (a plain ustar tar of a maven repository root plus SHA256SUMS and SOURCE-SHA, the shape terra-build.sh and release-remote make) and its RELEASE record.
public final class TerraFixture {
    public static final String PIN = "96f7df9ae661" + "0".repeat(28);
    public static final String OTHER_PIN = "5555aaaa6666" + "1".repeat(28);
    public static final String JAR_PATH = "org/pragmatica-lite/core/1.0/core-1.0.jar";

    private TerraFixture() {}

    public static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    public static String name(String pin) {
        return "terra-" + pin.substring(0, 12) + ".tar";
    }

    /// The tar: `jar` is the jar's bytes, `listed` the bytes SHA256SUMS describes (equal for a good tar), `sourceSha` what SOURCE-SHA holds.
    public static byte[] tar(String sourceSha, String jar, String listed, String... extraFiles) throws Exception {
        var out = new ByteArrayOutputStream();

        entry(out, "org/", null);
        entry(out, "org/pragmatica-lite/", null);
        entry(out, "org/pragmatica-lite/core/", null);
        entry(out, "org/pragmatica-lite/core/1.0/", null);
        entry(out, JAR_PATH, jar.getBytes(StandardCharsets.UTF_8));
        entry(out, "SHA256SUMS", (sha256(listed.getBytes(StandardCharsets.UTF_8)) + "  " + JAR_PATH + "\n").getBytes(StandardCharsets.UTF_8));
        entry(out, "SOURCE-SHA", (sourceSha + "\n").getBytes(StandardCharsets.UTF_8));

        for (var i = 0; i + 1 < extraFiles.length; i += 2) {
            entry(out, extraFiles[i], extraFiles[i + 1].getBytes(StandardCharsets.UTF_8));
        }

        out.write(new byte[1024]);

        return out.toByteArray();
    }

    /// A good tar plus ONE hostile member: `type` is the ustar typeflag ('0' file, '2' symlink, '1' hardlink, '3' char device, '4' block device, '6' fifo), `link` its link name. The member
    /// comes first, or last when `afterGood` (after every good entry, so a filter that only looks at the head of the list is caught).
    public static byte[] tarWithMember(String pin, String name, char type, String link, boolean afterGood) throws Exception {
        var out = new ByteArrayOutputStream();
        var good = tar(pin);
        var data = type == '0' ? "x".getBytes(StandardCharsets.UTF_8) : null;

        if (!afterGood) {
            entry(out, name, data, type, link);
        }

        out.write(good, 0, good.length - 1024);

        if (afterGood) {
            entry(out, name, data, type, link);
        }

        out.write(new byte[1024]);

        return out.toByteArray();
    }

    public static byte[] tar(String pin) throws Exception {
        return tar(pin, "JAR-BYTES", "JAR-BYTES");
    }

    private static void entry(ByteArrayOutputStream out, String name, byte[] data) throws IOException {
        entry(out, name, data, data == null ? '5' : '0', null);
    }

    private static void entry(ByteArrayOutputStream out, String name, byte[] data, char type, String link) throws IOException {
        var header = new byte[512];

        put(header, 0, name, 100);
        put(header, 100, data == null ? "0000755" : "0000644", 8);
        put(header, 108, "0000000", 8);
        put(header, 116, "0000000", 8);
        put(header, 124, String.format("%011o", data == null ? 0 : data.length), 12);
        put(header, 136, "00000000000", 12);
        java.util.Arrays.fill(header, 148, 156, (byte) ' ');
        header[156] = (byte) type;
        if (link != null) {
            put(header, 157, link, 100);
        }
        put(header, 257, "ustar", 6);
        put(header, 263, "00", 2);

        var sum = 0;

        for (var b : header) {
            sum += b & 0xff;
        }

        put(header, 148, String.format("%06o", sum), 7);
        header[155] = ' ';
        out.write(header);

        if (data != null) {
            out.write(data);
            out.write(new byte[(512 - data.length % 512) % 512]);
        }
    }

    private static void put(byte[] header, int at, String text, int width) {
        var bytes = text.getBytes(StandardCharsets.US_ASCII);

        System.arraycopy(bytes, 0, header, at, Math.min(bytes.length, width));
    }

    static String record(String tip, String pin, String digest) {
        return "sha " + tip + "\nrepo pragmaticalabs/temper\nartifact " + "0".repeat(64) + "  agent-" + tip + ".tar\nartifact " + digest + "  " + name(pin) + "\n";
    }

    /// Stages the tar and a RELEASE record naming `digest` for it under srv/temper/incoming of the fixture's root; returns the tar's real sha256.
    static String stage(SeedHostFixture fx, byte[] tar, String pin, String tip, String digest) throws Exception {
        var real = sha256(tar);

        java.nio.file.Files.createDirectories(fx.root.resolve("srv/temper/incoming"));
        java.nio.file.Files.write(fx.root.resolve("srv/temper/incoming/" + name(pin)), tar);
        fx.plant("srv/temper/incoming/RELEASE-RECORD", record(tip, pin, digest == null ? real : digest));
        fx.tighten();

        return real;
    }
}
