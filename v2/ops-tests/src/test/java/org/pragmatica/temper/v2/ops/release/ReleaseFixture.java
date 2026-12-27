package org.pragmatica.temper.v2.ops.release;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.pragmatica.temper.v2.ops.HermeticProcess;

/// `ops/v2/release/release-build` and `release-gate` against fakes: never the network. The scripts run from a fixture git checkout `src` that holds copies of
/// the real scripts, the real temper-terms, the committed smoke terms and the Terra pin. `gh` prints `gh/list.json` for `run list` and `gh/view-<id>.json`
/// for `run view`. `mvn` lays out the files the real build makes, shaped by `mvnMode`; `java -jar X --version` prints the `version` line of the fake jar X.
/// Every fake appends its arguments to `trace`.
final class ReleaseFixture {
    static final Path OPS = Path.of("..", "..", "ops", "v2").toAbsolutePath().normalize();
    static final Path TERMS = Path.of("..", "temper-terms", "src", "main", "python", "temper-terms").toAbsolutePath().normalize();
    static final Path PIN = Path.of("..", "ci", "terra-pin").toAbsolutePath().normalize();
    static final String JAR = "org/pragmatica-lite/core/1.0/core-1.0.jar";

    record Out(int rc, String out) {}

    final Path src;
    final Path gh;
    final Path terra;
    final Path out;
    final String sha;
    final String terraTar;
    String mvnMode = "good";

    private final Path bin;
    private final Path trace;

    /// `mutant`: the guard to disable in the fixture's copy of release-build (its one line, tagged `# guard:<id>` in bash or `# pyguard:<id>` in the
    /// embedded python, becomes a no-op), or empty for the script as committed.
    ReleaseFixture(Path work, String mutant) throws Exception {
        src = Files.createDirectories(work.resolve("src"));
        gh = Files.createDirectories(work.resolve("gh"));
        bin = Files.createDirectories(work.resolve("bin"));
        terra = Files.createDirectories(work.resolve("terra"));
        out = work.resolve("release");
        trace = Files.writeString(work.resolve("trace"), "");
        copy(OPS.resolve("release/release-build"), "ops/v2/release/release-build");
        copy(OPS.resolve("release/release-gate"), "ops/v2/release/release-gate");
        copy(OPS.resolve("release/terra-names"), "ops/v2/release/terra-names");
        copy(OPS.resolve("release/smoke-terms.toml"), "ops/v2/release/smoke-terms.toml");
        copy(OPS.resolve("lib/root-io"), "ops/v2/lib/root-io");
        for (var file : List.of("setup/pack", "setup/builder.py", "setup/controller.py", "setup/machine.py", "provision/toolchain", "provision/docker-root", "lib/dockerd-narrow", "lib/busctl-shim/busctl",
                                "agent/temper-agent.service")) {
            copy(OPS.resolve(file), "ops/v2/" + file);
        }
        copy(TERMS, "v2/temper-terms/src/main/python/temper-terms");
        copy(PIN, "v2/ci/terra-pin");
        Files.writeString(src.resolve(".gitignore"), "target/\n");
        if (!mutant.isEmpty()) {
            disable(mutant);
        }
        git("init", "-q", "-b", "main");
        git("config", "gc.auto", "0");
        git("config", "maintenance.auto", "false");
        git("config", "gc.autoDetach", "false");
        git("add", "-A");
        commit("fixture");
        sha = git("rev-parse", "HEAD").out().trim();

        var pin = Files.readString(PIN).trim();

        terraTar = "terra-" + pin.substring(0, 12) + ".tar";
        Files.createDirectories(terra.resolve(JAR).getParent());
        Files.writeString(terra.resolve(JAR), "JAR-BYTES\n");
        Files.writeString(terra.resolve("SHA256SUMS"), sha256("JAR-BYTES\n".getBytes(StandardCharsets.UTF_8)) + "  " + JAR + "\n");
        Files.writeString(terra.resolve("SOURCE-SHA"), pin + "\n");
        tool("mvn", MVN);
        tool("gh", GH);
        tool("java", JAVA);
        Files.writeString(bin.resolve("mkzip.py"), MKZIP);
    }

    private void disable(String guard) throws IOException {
        var file = src.resolve("ops/v2/release/release-build");
        var lines = new ArrayList<String>();
        var hits = 0;

        for (var line : Files.readAllLines(file)) {
            var indent = line.substring(0, line.length() - line.stripLeading().length());

            if (line.endsWith("# guard:" + guard) || line.endsWith("# pyguard:" + guard)) {
                lines.add(indent + (line.endsWith("# guard:" + guard) ? ":" : "pass"));
                hits++;
            } else {
                lines.add(line);
            }
        }
        if (hits != 1) {
            throw new AssertionError("guard " + guard + " tags " + hits + " lines, not exactly one");
        }
        Files.write(file, lines);
    }

    private void copy(Path from, String to) throws IOException {
        var target = src.resolve(to);

        Files.createDirectories(target.getParent());
        Files.copy(from, target);
        Files.setPosixFilePermissions(target, PosixFilePermissions.fromString(Files.isExecutable(from) ? "rwxr-xr-x" : "rw-r--r--"));
    }

    private void tool(String name, String body) throws IOException {
        Files.setPosixFilePermissions(Files.writeString(bin.resolve(name), body), PosixFilePermissions.fromString("rwxr-xr-x"));
    }

    Out git(String... args) throws Exception {
        var command = new ArrayList<>(List.of("git", "-C", src.toString()));

        command.addAll(List.of(args));
        return exec(command);
    }

    void commit(String message) throws Exception {
        git("-c", "user.email=t@example.invalid", "-c", "user.name=t", "commit", "-q", "--allow-empty", "-m", message);
    }

    Out build() throws Exception {
        return exec(List.of(src.resolve("ops/v2/release/release-build").toString(), sha, terra.toString(), out.toString()));
    }

    Out gate() throws Exception {
        return exec(List.of(src.resolve("ops/v2/release/release-gate").toString(), "owner/name", sha));
    }

    private Out exec(List<String> command) throws Exception {
        var builder = HermeticProcess.cleared(HermeticProcess.builder(command));
        var log = Files.createTempFile("release-out", ".txt");

        builder.environment().putAll(Map.of("PATH", bin + ":/usr/bin:/bin", "FAKE_GH", gh.toString(), "FAKE_TRACE", trace.toString(), "FAKE_MVN_MODE", mvnMode,
                                            "FAKE_MKZIP", bin.resolve("mkzip.py").toString(), "RELEASE_SMOKE_TIMEOUT", "3"));
        builder.redirectErrorStream(true);
        builder.redirectOutput(log.toFile());

        var process = HermeticProcess.start(builder);

        if (!process.waitFor(100, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("timed out: " + command);
        }

        var text = Files.readString(log);

        Files.delete(log);
        return new Out(process.exitValue(), text);
    }

    String trace() throws IOException {
        return Files.readString(trace);
    }

    /// The names of the files written to the output directory; empty when it does not exist.
    List<String> written() throws IOException {
        if (!Files.exists(out)) {
            return List.of();
        }
        try (var all = Files.list(out)) {
            return all.map(p -> p.getFileName().toString()).collect(Collectors.toList());
        }
    }

    static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    // ---- the fakes -------------------------------------------------------------------------------------------------------------------------

    static final String GH = """
        #!/bin/bash
        echo "gh $*" >> "$FAKE_TRACE"
        case "$1 $2" in
          "run list") cat "$FAKE_GH/list.json";;
          "run view") cat "$FAKE_GH/view-$3.json";;
          *) echo "fake gh: unexpected $*" >&2; exit 1;;
        esac
        """;

    /// `java -jar X --version` prints the `version` line of the fake jar X, after sleeping the seconds of its `sleep` line when it has one.
    static final String JAVA = """
        #!/bin/bash
        echo "java $*" >> "$FAKE_TRACE"
        if [ "$1" = -jar ] && [ "$3" = --version ]; then
          s=$(sed -n 's/^sleep //p' "$2"); [ -z "$s" ] || sleep "$s"
          v=$(sed -n 's/^version //p' "$2"); [ -n "$v" ] || { echo "Error: Invalid or corrupt jarfile $2" >&2; exit 1; }
          echo "$v"; exit 0
        fi
        echo "fake java: unexpected $*" >&2; exit 1
        """;

    /// The real build's outputs at the paths the release reads: the agent bundle agent-<tip>.tar (+ .sha256) with the jar the fake java runs, and
    /// temperd's release dir with temperd-terra.zip (laid out as the real Terra archive: mkzip.py) and RELEASE-<HEAD>.sha256 (release-sha256.sh
    /// names it by the checkout's commit). Modes: good; fail (the build is red); other-version (the jar answers another SHA); broken-jar (the jar
    /// is not runnable); slow-jar (the jar takes 8 s to answer); broken-terms (the bundle's temper-terms fails); move-head (the build commits);
    /// touch-tracked (the build edits a tracked file); two-releases (a second RELEASE-*.sha256 beside the right one); zip-* (mkzip.py's modes).
    static final String MVN = """
        #!/bin/bash
        echo "mvn $*" >> "$FAKE_TRACE"
        echo "mvn-head $(git rev-parse HEAD)" >> "$FAKE_TRACE"
        tip=dev; for a in "$@"; do case "$a" in -Dtemper.tip=*) tip=${a#*=};; esac; done
        mode=${FAKE_MVN_MODE:-good}
        [ "$mode" = fail ] && { echo "[ERROR] BUILD FAILURE"; exit 1; }
        version=$tip; [ "$mode" = other-version ] && version=2222222222222222222222222222222222222222
        a=v2/temper-agent/target; mkdir -p "$a/b"
        if [ "$mode" = broken-jar ]; then printf 'PK\\003\\004 truncated\\n' > "$a/b/agent.jar"; else printf 'version %s\\n' "$version" > "$a/b/agent.jar"; fi
        [ "$mode" = slow-jar ] && printf 'sleep 8\\n' >> "$a/b/agent.jar"
        printf '#!/bin/sh\\nexec java -jar agent.jar\\n' > "$a/b/job.sh"
        cp v2/temper-terms/src/main/python/temper-terms "$a/b/temper-terms"
        [ "$mode" = broken-terms ] && printf '#!/usr/bin/python3 -I\\nimport sys\\nsys.exit(83)\\n' > "$a/b/temper-terms"
        chmod 755 "$a/b/job.sh" "$a/b/temper-terms"
        tar -c -f "$a/agent-$tip.tar" -C "$a/b" agent.jar job.sh temper-terms
        (cd "$a" && sha256sum "agent-$tip.tar" > "agent-$tip.tar.sha256")
        r=v2/temperd/target/release; mkdir -p "$r"
        python3 -I "$FAKE_MKZIP" "$r/temperd-terra.zip" "$tip" "$mode" || exit 1
        (cd "$r" && sha256sum temperd-terra.zip > "RELEASE-$(git rev-parse HEAD).sha256")
        [ "$mode" = two-releases ] && cp "$r/RELEASE-$(git rev-parse HEAD).sha256" "$r/RELEASE-3333333333333333333333333333333333333333.sha256"
        [ "$mode" = touch-tracked ] && printf '# edited by the build\\n' >> ops/v2/release/smoke-terms.toml
        [ "$mode" = move-head ] && git -c user.email=b@example.invalid -c user.name=b commit -q --allow-empty -m "the build committed"
        echo "[INFO] BUILD SUCCESS"
        """;

    /// temperd-terra.zip as the real Terra archive lays it out (read from the 6545c85c8 release on bigboy, 2026-12-10): .terra-distribution,
    /// SHA256SUMS over lib/, bin/terra, application/{terra,blueprint}.toml, and lib/ with temperd's own jar, whose manifest carries
    /// Implementation-Version = the tip. Modes: zip-crc (a stored byte of a lib jar flipped after writing: the CRC no longer matches), zip-missing
    /// (no application/terra.toml), zip-sums (SHA256SUMS states a wrong hash for one jar), zip-stamp (temperd's jar says another SHA).
    static final String MKZIP = """
        import hashlib, io, sys, zipfile
        out, tip, mode = sys.argv[1:4]
        def jar(version):
            b = io.BytesIO()
            with zipfile.ZipFile(b, "w") as z:
                z.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\\r\\nImplementation-Version: %s\\r\\n\\r\\n" % version)
            return b.getvalue()
        stamp = "2222222222222222222222222222222222222222" if mode == "zip-stamp" else tip
        libs = {"lib/org.pragmatica.temper.v2_temperd_jar_0.1.0-SNAPSHOT.jar": jar(stamp),
                "lib/org.pragmatica-lite_core_jar_1.0.0-rc5.jar": b"core-jar-bytes" * 64}
        sums = "".join("%s  %s\\n" % ("0" * 64 if mode == "zip-sums" and "core" in name else hashlib.sha256(data).hexdigest(), name)
                       for name, data in sorted(libs.items()))
        entries = {".terra-distribution": "Terra distribution format 1\\n", "SHA256SUMS": sums, "bin/terra": "#!/bin/sh\\n",
                   "application/blueprint.toml": "", "application/terra.toml": ""}
        if mode == "zip-missing":
            del entries["application/terra.toml"]
        with zipfile.ZipFile(out, "w", zipfile.ZIP_STORED) as z:
            for name, data in list(entries.items()) + list(libs.items()):
                z.writestr(name, data)
        if mode == "zip-crc":
            data = bytearray(open(out, "rb").read())
            data[data.find(b"core-jar-bytes") + 3] ^= 0x20
            open(out, "wb").write(bytes(data))
        """;
}
