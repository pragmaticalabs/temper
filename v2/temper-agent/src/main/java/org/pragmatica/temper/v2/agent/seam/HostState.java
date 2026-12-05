package org.pragmatica.temper.v2.agent.seam;

import org.pragmatica.lang.Option;
import org.pragmatica.lang.Result;


/// The files the agent and its operators own, not the kernel's: the ticket directories under the state directory and the terms file.
/// Their text is JSON or an operator's file, never a `/proc` or `/sys` table, so it has no `Grammar`; it still enters the agent
/// through the seam only (`HostFiles` is asked for text nowhere outside this package, `HostReadGateTest`) (MARKED GUESS G6: a seam
/// door for state files rather than a grammar per file; the gate's pattern fits it, the design rows do not say).
public sealed interface HostState {
    /// The file's text and proof of its absence, as `HostFiles.find`: `none` when the host answers no such file.
    static Result<Option<String>> find(HostFiles files, String path) {
        return files.find(path);
    }

    record unused() implements HostState {}
}
