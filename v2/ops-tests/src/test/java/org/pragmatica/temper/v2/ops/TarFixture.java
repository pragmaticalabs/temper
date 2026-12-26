package org.pragmatica.temper.v2.ops;

import java.security.MessageDigest;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

/// Fabricates the .tar.gz a vendor ships (python3's tarfile: the JDK has no tar writer) for the tests of `root-io install-tarball` and of the provisioner's toolchain step.
public final class TarFixture {
    private TarFixture() {}

    /// One entry: kind d (dir), f (file, mode 0755 when `exec`), l (symlink to `arg`), h (hard link to `arg`), p (FIFO).
    public record E(String kind, String name, String arg) {
        public static E dir(String n) { return new E("d", n, ""); }
        public static E file(String n, String content) { return new E("f", n, content); }
        public static E exec(String n, String content) { return new E("x", n, content); }
        public static E link(String n, String target) { return new E("l", n, target); }
        public static E hard(String n, String target) { return new E("h", n, target); }
        public static E fifo(String n) { return new E("p", n, ""); }
    }

    public static byte[] tarGz(E... entries) throws Exception {
        var script = """
            import sys, io, tarfile, gzip
            buf = io.BytesIO()
            # mtime=0 in the gzip header: the same entries give the same bytes (and digest) in every fixture and second; tar entry mtimes are already 0
            with gzip.GzipFile(fileobj=buf, mode="wb", mtime=0) as gz, tarfile.open(fileobj=gz, mode="w") as tf:
                for line in sys.stdin.read().split("\\n"):
                    if not line:
                        continue
                    kind, name, arg = line.split("\\t")
                    arg = arg.encode().decode("unicode_escape")
                    ti = tarfile.TarInfo(name)
                    if kind == "d":
                        ti.type = tarfile.DIRTYPE; ti.mode = 0o755; tf.addfile(ti)
                    elif kind in "fx":
                        data = arg.encode(); ti.size = len(data); ti.mode = 0o755 if kind == "x" else 0o644; tf.addfile(ti, io.BytesIO(data))
                    elif kind == "l":
                        ti.type = tarfile.SYMTYPE; ti.linkname = arg; tf.addfile(ti)
                    elif kind == "h":
                        ti.type = tarfile.LNKTYPE; ti.linkname = arg; tf.addfile(ti)
                    elif kind == "p":
                        ti.type = tarfile.FIFOTYPE; tf.addfile(ti)
            sys.stdout.buffer.write(buf.getvalue())
            """;
        var spec = new StringBuilder();

        for (var e : entries) {
            spec.append(e.kind()).append('\t').append(e.name()).append('\t').append(e.arg().replace("\\", "\\\\").replace("\n", "\\n")).append('\n');  // one entry per line: a multi-line file body travels escaped
        }
        var process = HermeticProcess.start(new ProcessBuilder("python3", "-I", "-c", script));

        process.getOutputStream().write(spec.toString().getBytes());
        process.getOutputStream().close();
        var bytes = process.getInputStream().readAllBytes();

        assertThat(process.waitFor()).as(new String(process.getErrorStream().readAllBytes())).isZero();

        return bytes;
    }

    public static String digest(String algo, byte[] bytes) throws Exception {
        return algo.toLowerCase().replace("-", "") + ":" + HexFormat.of().formatHex(MessageDigest.getInstance(algo).digest(bytes));
    }

}
