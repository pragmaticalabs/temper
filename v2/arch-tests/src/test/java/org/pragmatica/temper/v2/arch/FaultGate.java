package org.pragmatica.temper.v2.arch;

import java.util.ArrayList;
import java.util.List;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;

/// The log gate's rules (CTO C-V210-ACCEPT, pre-rehearsal gate): every 5xx a temperd route answers and every alarm it serves passes
/// through `FaultLog`, the one class that writes the journal line. A class outside `FaultLog` is red when it
///
/// - ROUTER: builds a router with `SliceRouter.sliceRouter(..)`: a router built past `FaultLog.router` answers a 5xx no line names;
/// - FACTORY: implements `SliceRouterFactory` and does not use `FaultLog` (a route factory that hands Terra a router of another source);
/// - ALARM: calls `Alarms.list(..)` and does not use `FaultLog` (an alarm list served with no line).
///
/// The limit, stated: the gate sees a call, not what a router does with it; a class that calls `FaultLog.router` and then discards
/// the result is not seen, which the Gate and Fleet slice tests (a real 5xx and a real alarm reaching stderr) cover.
final class FaultGate {
    static final String FAULT_LOG = "org.pragmatica.temper.v2.temperd.fault.FaultLog";
    static final String SLICE_ROUTER = "org.pragmatica.aether.http.adapter.SliceRouter";
    static final String SLICE_ROUTER_FACTORY = "org.pragmatica.aether.http.adapter.SliceRouterFactory";
    static final String ALARMS = "org.pragmatica.temper.v2.controller.Alarms";

    private FaultGate() {}

    static List<String> violations(JavaClasses classes) {
        var found = new ArrayList<String>();

        for (var javaClass : classes) {
            if (isFaultLog(javaClass)) {
                continue;
            }
            if (calls(javaClass, SLICE_ROUTER, "sliceRouter")) {
                found.add("ROUTER " + javaClass.getName() + " builds a router with SliceRouter.sliceRouter, past FaultLog.router");
            }
            if (isFactory(javaClass) && !usesFaultLog(javaClass)) {
                found.add("FACTORY " + javaClass.getName() + " is a SliceRouterFactory that does not use FaultLog");
            }
            if (calls(javaClass, ALARMS, "list") && !usesFaultLog(javaClass)) {
                found.add("ALARM " + javaClass.getName() + " calls Alarms.list and does not use FaultLog");
            }
        }

        return found;
    }

    /// The route factories among `classes`: the instrument for a vacuous green (a gate that sees no factory proves nothing).
    static List<JavaClass> factories(JavaClasses classes) {
        return classes.stream().filter(FaultGate::isFactory).toList();
    }

    private static boolean isFaultLog(JavaClass javaClass) {
        return javaClass.getName().equals(FAULT_LOG) || javaClass.getName().startsWith(FAULT_LOG + "$");
    }

    private static boolean isFactory(JavaClass javaClass) {
        return !javaClass.isInterface() && javaClass.getAllRawInterfaces().stream().anyMatch(type -> type.getName().equals(SLICE_ROUTER_FACTORY));
    }

    private static boolean usesFaultLog(JavaClass javaClass) {
        return javaClass.getDirectDependenciesFromSelf().stream().anyMatch(dependency -> dependency.getTargetClass().getName().equals(FAULT_LOG));
    }

    private static boolean calls(JavaClass javaClass, String owner, String method) {
        return javaClass.getMethodCallsFromSelf()
                        .stream()
                        .anyMatch(call -> call.getTargetOwner().getName().equals(owner) && call.getName().equals(method));
    }
}
