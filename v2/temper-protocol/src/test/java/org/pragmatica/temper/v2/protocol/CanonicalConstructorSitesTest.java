package org.pragmatica.temper.v2.protocol;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Round 2, item 3 (L4): a canonical constructor refuses by exception, so no main-code path may call one except the factory of
/// the type itself (the JSON read goes through reflection, and has no source site). The scan reads the main sources and fails on
/// every `new <ProtocolRecord>(` and `<ProtocolRecord>::new` outside the source file that owns the record, written with the simple
/// name, an enclosing type or the package in front (`new a.b.Type(`, `a.b.Type::new`). The record names come from the package
/// (`ProtocolTypes`), never from a list.
///
/// Stated limit: the scan reads source text, so a site that reflection builds at run time is out of its reach
/// (`getDeclaredConstructors()[0].newInstance(...)`, `MethodHandles`, `Class.forName(...)`); only the source tree of main code
/// is scanned. The canonical constructor's own non-null check, swept by `ComponentsNonNullTest`, is what holds for those.
class CanonicalConstructorSitesTest {
    private static final Path MAIN = Path.of("src/main/java");
    private static final Pattern SITE = Pattern.compile("\\bnew\\s+([A-Za-z_][\\w.]*)\\s*[(<]|\\b([A-Za-z_][\\w.]*)::new\\b");
    private static final Pattern COMMENT_OR_STRING = Pattern.compile("/\\*.*?\\*/|//[^\\n]*|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])'", Pattern.DOTALL);

    /// A protocol record: its simple name, the names it is nested in (outermost first), and the file stem that owns it.
    private record Owned(String pkg, String simple, List<String> enclosing, String file) {}

    private static List<Owned> records() {
        var owned = new ArrayList<Owned>();
        for (var type : ProtocolTypes.all()) {
            if (type.isRecord()) {
                var enclosing = new ArrayList<String>();
                for (var outer = type.getEnclosingClass(); outer != null; outer = outer.getEnclosingClass()) {
                    enclosing.add(0, outer.getSimpleName());
                }
                owned.add(new Owned(type.getPackageName(), type.getSimpleName(), enclosing, enclosing.isEmpty() ? type.getSimpleName() : enclosing.get(0)));
            }
        }
        return owned;
    }

    /// The sites in one source file (its text and the stem of its name) that construct a protocol record owned by another file.
    static List<String> foreignSites(String stem, String source, List<Owned> records) {
        var code = COMMENT_OR_STRING.matcher(source).replaceAll(" ");
        var found = new ArrayList<String>();
        var matcher = SITE.matcher(code);
        while (matcher.find()) {
            var name = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            var parts = List.of(name.split("\\."));
            var simple = parts.get(parts.size() - 1);
            // a package is a leading run of lower-case segments; the types follow
            var firstType = 0;
            while (firstType < parts.size() - 1 && Character.isLowerCase(parts.get(firstType).charAt(0))) {
                firstType++;
            }
            var pkg = String.join(".", parts.subList(0, firstType));
            var outer = firstType < parts.size() - 1 ? parts.get(parts.size() - 2) : "";
            var candidates = records.stream()
                                    .filter(owned -> owned.simple().equals(simple))
                                    .filter(owned -> pkg.isEmpty() || owned.pkg().equals(pkg))
                                    .filter(owned -> outer.isEmpty() || owned.enclosing().contains(outer))
                                    .toList();
            if (!candidates.isEmpty() && candidates.stream().noneMatch(owned -> owned.file().equals(stem))) {
                found.add(stem + ": " + matcher.group());
            }
        }
        return found;
    }

    @Test
    void noMainCodeConstructsAProtocolRecord_outsideItsOwnFile() throws IOException {
        var records = records();
        // control: the enumeration and the sources were found (a scan over nothing is green)
        assertThat(records).extracting(Owned::simple).contains("TicketRecord", "Spec", "Exited", "Passed");
        var violations = new ArrayList<String>();
        var scanned = 0;
        try (Stream<Path> files = Files.walk(MAIN)) {
            for (var file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                var name = file.getFileName().toString();
                violations.addAll(foreignSites(name.substring(0, name.length() - ".java".length()), Files.readString(file), records));
                scanned++;
            }
        }
        assertThat(scanned).isGreaterThan(30);
        assertThat(violations).as("canonical-constructor sites outside the owning type").isEmpty();
    }

    /// The instrument can go red: a foreign site, in either spelling, is found; the owner's own site, a comment and a string are not.
    @Test
    void theScan_findsAForeignSite_andOnlyThat() {
        var records = records();
        var foreign = "class Other { Object a() { return new StoredVerdict(null, 0); } Object b() { return Exit.Exited::new; } Object c() { return new Exit.Oom(); } }";
        var own = "class StoredVerdict { Object a() { return new StoredVerdict(null, 0); } }";
        var quiet = "class Other { /* new TicketRecord(1) */ // new Spec(2)\n String s = \"new Counts(3)\"; Object o = new java.util.ArrayList<String>(); }";

        assertThat(foreignSites("Other", foreign, records)).hasSize(3);
        assertThat(foreignSites("StoredVerdict", own, records)).isEmpty();
        assertThat(foreignSites("Other", quiet, records)).isEmpty();
    }

    /// Round 3, item 2 (L1): a package-qualified site, `new a.b.Type(` and `a.b.Type::new`, is a site too; the same simple name in
    /// another package is not.
    @Test
    void theScan_findsAPackageQualifiedSite_inBothSpellings() {
        var records = records();
        var foreign = "class Other { Object a() { return new org.pragmatica.temper.v2.protocol.spec.Spec(null); } "
                      + "Object b() { return org.pragmatica.temper.v2.protocol.spec.Spec::new; } }";
        var otherPackage = "class Other { Object a() { return new elsewhere.pkg.Spec(null); } Object b() { return elsewhere.pkg.Spec::new; } }";

        assertThat(foreignSites("Other", foreign, records)).hasSize(2);
        assertThat(foreignSites("Other", otherPackage, records)).isEmpty();
    }
}
