package org.pragmatica.temper.archfixtures;

import org.pragmatica.aether.http.adapter.SliceRouterFactory;

/// Failure input: a route factory that does not use FaultLog (abstract: the failure is its type and its dependencies, not its body).
public abstract class FactoryPastTheGate implements SliceRouterFactory<Object> {}
