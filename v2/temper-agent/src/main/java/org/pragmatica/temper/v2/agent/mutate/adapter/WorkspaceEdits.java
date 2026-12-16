package org.pragmatica.temper.v2.agent.mutate.adapter;

import java.nio.file.Path;

import org.pragmatica.lang.Cause;
import org.pragmatica.lang.Functions.Fn1;
import org.pragmatica.lang.Result;
import org.pragmatica.lang.Unit;
import org.pragmatica.lang.Verify;
import org.pragmatica.lang.utils.Causes;
import org.pragmatica.temper.v2.agent.mutate.Edits;
import org.pragmatica.temper.v2.protocol.spec.MutantDef;
import org.pragmatica.temper.v2.agent.seam.HostError;
import org.pragmatica.temper.v2.protocol.check.Components;


/// The edits over the ticket's workspace (MU6). A definition applies only when its `oldText` is there exactly once; the file is read
/// whole and written back whole. A restore writes the original text (a write is a new mtime: memory `mutation-harness-mtime-poisoning`)
/// and re-reads it: the sha256 of what is on disk must be the original's, or the restore is a failure that aborts the ticket. A file
/// outside the workspace, or one reached through a symlink, is refused by `WorkspaceFiles`, at every read and write.
public record WorkspaceEdits(Path workspace) implements Edits {
    private static final Fn1<Cause, String> NOT_ONCE = Causes.forOneValue("The text to replace is not in the file exactly once: %s");

    private static final Fn1<Cause, String> NOT_RESTORED = Causes.forOneValue("The restored file is not the original: %s");

    public WorkspaceEdits(Path workspace) {
        this.workspace = workspace.normalize();
        Components.nonNull(this);
    }

    public static WorkspaceEdits workspaceEdits(Path workspace) {
        return new WorkspaceEdits(workspace);
    }

    @Override
    public Result<Original> apply(MutantDef definition) {
        return text(definition.file()).flatMap(text -> Verify.ensure(text,
                                                                     present -> once(present,
                                                                                     definition.oldText()),
                                                                     _ -> NOT_ONCE.apply(definition.id())))
                   .flatMap(text -> edited(definition, text));
    }

    @Override
    public Result<Unit> restore(Original original) {
        return WorkspaceFiles.write(workspace,
                                    original.file(),
                                    original.text())
                             .flatMap(_ -> text(original.file()))
                             .flatMap(Digests::sha256)
                             .flatMap(hash -> Verify.ensure(hash,
                                                            original.sha256()::equals,
                                                            _ -> NOT_RESTORED.apply(original.file())))
                             .map(_ -> Unit.unit());
    }

    private Result<Original> edited(MutantDef definition, String text) {
        return Digests.sha256(text).flatMap(hash -> WorkspaceFiles.write(workspace,
                                                                         definition.file(),
                                                                         text.replace(definition.oldText(),
                                                                                      definition.newText()))
                                                                  .map(_ -> Original.original(definition.file(),
                                                                                              text,
                                                                                              hash)));
    }

    /// `oldText` occurs exactly once: the text is shorter by one occurrence's length when it is cut out (an empty `oldText` is never once).
    private static boolean once(String text, String oldText) {
        return ! oldText.isEmpty() && text.length() - text.replace(oldText, "")
                                                          .length() == oldText.length();
    }

    /// The file's text, read through the one confinement (`WorkspaceFiles`): a file that is not there is a failure.
    private Result<String> text(String file) {
        return WorkspaceFiles.find(workspace, file).flatMap(found -> found.toResult(HostError.Absent.absent(file)));
    }
}
