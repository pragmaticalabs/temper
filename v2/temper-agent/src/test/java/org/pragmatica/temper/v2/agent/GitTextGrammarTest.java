package org.pragmatica.temper.v2.agent;

import org.pragmatica.temper.v2.agent.seam.Grammar;
import org.pragmatica.temper.v2.agent.seam.HostTable;
import org.pragmatica.temper.v2.agent.seam.HostText;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;


/// The grammars of the text git answers to the source workspace (C-V226-R1 item 5), read by the one parser: the bundle's `HEAD` record, the
/// commit `HEAD` names, a tree with no changed path, and the opening line of the refusal for a missing base. Each failure input is its own
/// case: a text that fits none is unreadable, never a head, a clean tree or a missing base.
class GitTextGrammarTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final String PREREQUISITES = "error: Repository lacks these prerequisite commits:";

    @Test
    void theBundleHead_isTheShaOfTheOneHeadRecord() {
        assertThat(HostText.table(Grammar.BUNDLE_HEAD, SHA + " HEAD\n").flatMap(table -> table.word("head")).unwrap()).isEqualTo(SHA);
    }

    @Test
    void aBundleHeadListThatIsNotExactlyOneRecord_isUnreadable() {
        assertThat(HostText.table(Grammar.BUNDLE_HEAD, "").isFailure()).as("no HEAD ref").isTrue();
        assertThat(HostText.table(Grammar.BUNDLE_HEAD, SHA + " HEAD\n" + SHA + " HEAD\n").isFailure()).as("two records")
                  .isTrue();
        assertThat(HostText.table(Grammar.BUNDLE_HEAD, SHA + "\n").isFailure()).as("a record of one field").isTrue();
        assertThat(HostText.table(Grammar.BUNDLE_HEAD, SHA + " HEAD").isFailure()).as("cut inside the line").isTrue();
    }

    @Test
    void theCommitHead_isTheOneLineGitPrinted() {
        assertThat(HostText.table(Grammar.COMMIT_ID, SHA + "\n").flatMap(table -> table.word("sha")).unwrap()).isEqualTo(SHA);
        assertThat(HostText.table(Grammar.COMMIT_ID, "").isFailure()).isTrue();
        assertThat(HostText.table(Grammar.COMMIT_ID, SHA + "\nmore\n").isFailure()).isTrue();
    }

    @Test
    void aTreeWithNoChangedPath_isTheTextWithNoLine_andAnyLineIsUnreadable() {
        assertThat(HostText.table(Grammar.CLEAN_TREE, "").isSuccess()).isTrue();
        assertThat(HostText.table(Grammar.CLEAN_TREE, " M a.txt\n").isFailure()).isTrue();
        assertThat(HostText.table(Grammar.CLEAN_TREE, "?? new.txt\n").isFailure()).isTrue();
    }

    @Test
    void theMissingBaseRefusal_namesItsCommitsInOrder_andNoOtherLineNamesOne() {
        var second = "c".repeat(40);
        var text = PREREQUISITES + "\nerror: " + SHA + " \nerror: " + second + " a subject\nerror: no commit " + SHA + "\nerror: " + SHA + "0\n";

        assertThat(HostText.table(Grammar.PREREQUISITES_MISSING, text).flatMap(HostTable::list).unwrap()).containsExactly(SHA, second);
        assertThat(HostText.table(Grammar.PREREQUISITES_MISSING, PREREQUISITES + "\n").flatMap(HostTable::list).unwrap()).isEmpty();
    }

    @Test
    void theMissingBaseRefusal_isTheTextThatOpensWithGitsPrerequisiteLine_andNoOther() {
        assertThat(HostText.table(Grammar.PREREQUISITES_MISSING, PREREQUISITES + "\nerror: " + SHA + " \n").isSuccess()).isTrue();
        assertThat(HostText.table(Grammar.PREREQUISITES_MISSING, PREREQUISITES).isSuccess()).isTrue();
        assertThat(HostText.table(Grammar.PREREQUISITES_MISSING, "").isFailure()).as("empty").isTrue();
        assertThat(HostText.table(Grammar.PREREQUISITES_MISSING, "error: the word prerequisite appears elsewhere\n").isFailure()).isTrue();
        assertThat(HostText.table(Grammar.PREREQUISITES_MISSING, "fatal: x\n" + PREREQUISITES + "\n").isFailure()).as("not the opening line")
                  .isTrue();
    }
}
