package org.pragmatica.temper.v2.protocol;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import org.pragmatica.temper.v2.protocol.json.ProtocolJson;

/// Test instrument: every class of the protocol package tree, enumerated from the code source of the module itself (the
/// classes directory, or the jar), never from a hand list: a type added later is found here without anyone editing a test.
final class ProtocolTypes {
    private static final String ROOT = "org/pragmatica/temper/v2/protocol/";

    private ProtocolTypes() {}

    static List<Class<?>> all() {
        try {
            var location = Path.of(ProtocolJson.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            var names = Files.isDirectory(location) ? fromDirectory(location) : fromJar(location);
            var loader = ProtocolJson.class.getClassLoader();
            var types = new ArrayList<Class<?>>();
            for (var name : names) {
                var type = Class.forName(name, false, loader);
                if (!type.isAnonymousClass() && !type.isLocalClass() && !type.isSynthetic()) {
                    types.add(type);
                }
            }
            return types.stream().sorted((a, b) -> a.getName().compareTo(b.getName())).toList();
        } catch (URISyntaxException | IOException | ClassNotFoundException failed) {
            throw new IllegalStateException("cannot enumerate the protocol package: " + failed, failed);
        }
    }

    /// The failure message of a sweep that found types with no sample: it names each type and what to do ("add a sample for
    /// <Type>"), so a new protocol record turns the sweep red until someone writes its sample (round 3, item 3: that is the
    /// enforcement, no type goes unswept silently).
    static String addSampleFor(java.util.Collection<String> typeNames, String where) {
        return typeNames.stream().map(name -> "add a sample for " + name).collect(java.util.stream.Collectors.joining("; ")) + " (in " + where + ")";
    }

    private static List<String> fromDirectory(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root.resolve(ROOT))) {
            return files.map(root::relativize).map(Path::toString).filter(ProtocolTypes::isType).map(ProtocolTypes::className).toList();
        }
    }

    private static List<String> fromJar(Path jar) throws IOException {
        try (var file = new JarFile(jar.toFile())) {
            return file.stream().map(entry -> entry.getName()).filter(name -> name.startsWith(ROOT)).filter(ProtocolTypes::isType).map(ProtocolTypes::className).toList();
        }
    }

    private static boolean isType(String path) {
        return path.endsWith(".class") && !path.endsWith("package-info.class") && !path.endsWith("module-info.class");
    }

    private static String className(String path) {
        return path.substring(0, path.length() - ".class".length()).replace('/', '.').replace('\\', '.');
    }
}
