package org.pragmatica.temper.v2.cli;

import org.pragmatica.lang.Unit;


/// What a command that runs for long says while it runs; its answer is printed only at the end.
public interface Progress {
    Progress SILENT = _ -> Unit.unit();
    Unit say(String line);
}
