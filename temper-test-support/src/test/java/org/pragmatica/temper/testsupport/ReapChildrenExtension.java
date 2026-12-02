package org.pragmatica.temper.testsupport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ExtensionContext.Namespace;
import org.junit.platform.commons.support.AnnotationSupport;


/// The enforcer of "a test's child processes do not outlive the test" (#178), run by the harness, not by the tests:
///
/// - **per-test bound**: a watchdog started before each test kills the children the test started once it has run
///   [#BOUND_PROPERTY] seconds (default 900; `@ChildBound` overrides it per test or class). This is what ends a child that never ends
///   (a `while true` shell loop under a test that waits for it); the kill also unblocks the test's own `waitFor`.
/// - **after each test**, after its own `@AfterEach`: whatever the test started and left is killed, printed and appended to
///   `target/leaked-children.log`, so a test that depends on the reaper shows up by name.
/// - **after each class**, after its own `@AfterAll`: the same for what the class's fixtures started.
///
/// "Started by the test" means: not alive when the test (class) began, so a class-scoped fixture (`@BeforeAll`) survives the tests of
/// its class. A module enables the extension with the service file `META-INF/services/org.junit.jupiter.api.extension.Extension` and
/// `junit.jupiter.extensions.autodetection.enabled=true` in `junit-platform.properties`. The macOS limit of orphan detection is
/// stated on [ChildReaper].
public final class ReapChildrenExtension implements BeforeAllCallback, AfterAllCallback, BeforeEachCallback, AfterEachCallback {
    /// The configuration parameter (`junit-platform.properties` or `-D`) holding the module's per-test bound in seconds.
    public static final String BOUND_PROPERTY = "temper.test.childBoundSeconds";
    static final long DEFAULT_BOUND_SECONDS = 900;
    static final Path LOG = Path.of("target", "leaked-children.log");

    private static final Namespace NAMESPACE = Namespace.create(ReapChildrenExtension.class);
    private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor(task -> {
        var thread = new Thread(task, "child-bound-watchdog");

        thread.setDaemon(true);
        return thread;
    });

    /// `ended` is guarded by the `Began` itself: the watchdog runs its reap holding that lock, so the test's end waits for a running
    /// watchdog (`FutureTask.cancel` cannot: it returns true while the task still runs) and a watchdog that has not begun never begins.
    private static final class Began {
        final Set<Long> before;
        ScheduledFuture<?> deadline;
        private boolean ended;

        Began(Set<Long> before) {
            this.before = before;
        }

        synchronized void fire(String where, long bound) {
            if (!ended) {
                report("bound of " + bound + " s exceeded by " + where, ChildReaper.reap(before));
            }
        }

        synchronized void end() {
            ended = true;
            deadline.cancel(false);
        }
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        context.getStore(NAMESPACE).put("class", ChildReaper.alive());
    }

    @Override
    @SuppressWarnings("unchecked")
    public void afterAll(ExtensionContext context) {
        var before = (Set<Long>) context.getStore(NAMESPACE).get("class", Set.class);

        report("class " + context.getRequiredTestClass().getName(), ChildReaper.reap(before == null ? Set.of() : before));
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        var began = new Began(ChildReaper.alive());
        var bound = boundSeconds(context);
        var where = nameOf(context);

        synchronized (began) {
            began.deadline = WATCHDOG.schedule(() -> began.fire(where, bound), bound, TimeUnit.SECONDS);
        }
        context.getStore(NAMESPACE).put("test", began);
    }

    @Override
    public void afterEach(ExtensionContext context) {
        var began = context.getStore(NAMESPACE).get("test", Began.class);

        if (began != null) {
            began.end();
        }
        report(nameOf(context), ChildReaper.reap(began == null ? Set.of() : began.before));
    }

    private static String nameOf(ExtensionContext context) {
        return context.getDisplayName() + " of " + context.getRequiredTestClass().getName();
    }

    static long boundSeconds(ExtensionContext context) {
        return AnnotationSupport.findAnnotation(context.getElement(), ChildBound.class)
                                .or(() -> AnnotationSupport.findAnnotation(context.getRequiredTestClass(), ChildBound.class))
                                .map(ChildBound::seconds)
                                .orElseGet(() -> context.getConfigurationParameter(BOUND_PROPERTY, Long::parseLong).orElse(DEFAULT_BOUND_SECONDS));
    }

    private static synchronized void report(String where, List<String> leaked) {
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
