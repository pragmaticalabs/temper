package org.pragmatica.temper.testsupport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;


/// Runs `ChildReaper.reap` after every test and every test class, after the test's own `@AfterEach` / `@AfterAll`: what is
/// left is a leak. Each leak is printed and appended to `target/leaked-children.log`, so a test that depends on the reaper
/// shows up by name. A module enables it with the service file `META-INF/services/org.junit.jupiter.api.extension.Extension`
/// and `junit.jupiter.extensions.autodetection.enabled=true`.
public final class ReapChildrenExtension implements AfterEachCallback, AfterAllCallback {
    static final Path LOG = Path.of("target", "leaked-children.log");

    @Override
    public void afterEach(ExtensionContext context) {
        report(context.getDisplayName() + " of " + context.getRequiredTestClass().getName(), ChildReaper.reap());
    }

    @Override
    public void afterAll(ExtensionContext context) {
        report("class " + context.getRequiredTestClass().getName(), ChildReaper.reap());
    }

    private static void report(String where, List<String> leaked) {
        if (leaked.isEmpty()) {
            return;
        }
        var text = new StringBuilder("[leaked children] ").append(where).append('\n');

        leaked.forEach(line -> text.append("  ").append(line).append('\n'));
        System.err.print(text);
        try {
            Files.createDirectories(LOG.getParent());
            Files.writeString(LOG, text, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println("[leaked children] cannot write " + LOG + ": " + e);
        }
    }
}
