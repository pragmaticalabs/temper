package org.pragmatica.temper.v2.ops.install;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper-keys place` reads a tar from stdin that the owner made; it is judged in memory and never extracted (K2, G6). Each input below is REFUSED with the
/// script's own sentence (rc 1 and `REFUSE: <what>`), never with a Python traceback (which is also rc 1): the message is the proof that the refusal is a
/// decision and not a crash, so a deleted TarError handler turns the non-tar rows red. Every test is one input.
class KeysTarTest {
    static final String TIP = "0123456789abcdef0123456789abcdef01234567";

    @TempDir
    Path tmp;

    KeysFixture fx;
    byte[] agent;

    private void ready() throws Exception {
        fx = new KeysFixture(tmp);
        agent = Files.readAllBytes(fx.generated().resolve("agent.env"));
    }

    private void refused(String why, byte[] stdin, String message) throws Exception {
        var out = fx.place(stdin, "--live", TIP);

        assertThat(out.rc()).as(why + ": " + out.text()).isEqualTo(1);
        assertThat(out.err()).as(why + ": <<a REFUSE sentence, not a traceback>>").startsWith("REFUSE: ").contains(message).doesNotContain("Traceback");
        assertThat(fx.root.resolve("etc/temper")).as(why + ": <<the host is untouched>>").doesNotExist();
        assertThat(fx.rioLog()).as(why).doesNotContain(" write ");
    }

    @Test
    void aHardlinkMemberIsRefusedAsNotARegularFile() throws Exception {
        ready();
        refused("hardlink", KeysFixture.tar(List.of(new KeysFixture.Entry("agent.env", '1', new byte[0], "/etc/shadow"))), "agent.env is not a regular file");
    }

    @Test
    void aCharacterDeviceMemberIsRefusedAsNotARegularFile() throws Exception {
        ready();
        refused("character device", KeysFixture.tar(List.of(new KeysFixture.Entry("agent.env", '3', new byte[0], ""))), "agent.env is not a regular file");
    }

    @Test
    void aBlockDeviceMemberIsRefusedAsNotARegularFile() throws Exception {
        ready();
        refused("block device", KeysFixture.tar(List.of(new KeysFixture.Entry("agent.env", '4', new byte[0], ""))), "agent.env is not a regular file");
    }

    @Test
    void aFifoMemberIsRefusedAsNotARegularFile() throws Exception {
        ready();
        refused("fifo", KeysFixture.tar(List.of(new KeysFixture.Entry("agent.env", '6', new byte[0], ""))), "agent.env is not a regular file");
    }

    @Test
    void anOversizeMemberIsRefusedByName() throws Exception {
        ready();
        refused("oversize member", KeysFixture.tar(List.of(KeysFixture.Entry.file("agent.env", new byte[20000]))), "agent.env is larger than 16384 bytes");
    }

    @Test
    void anOversizeStdinIsRefusedBeforeItIsParsed() throws Exception {
        ready();
        refused("oversize stdin", new byte[(1 << 20) + 1], "stdin is larger than 1048576 bytes");
    }

    @Test
    void aStreamThatIsNotATarIsRefusedAsNotATar() throws Exception {
        ready();
        refused("non-tar text", "this is not a tar archive, it is a sentence\n".getBytes(), "stdin is not a tar archive");
    }

    @Test
    void aTruncatedTarIsRefusedAsNotATar() throws Exception {
        ready();

        var whole = KeysFixture.tar(List.of(KeysFixture.Entry.file("agent.env", agent)));

        refused("truncated tar", java.util.Arrays.copyOf(whole, 540), "stdin is not a tar archive");
    }

    @Test
    void anEmptyStdinIsRefused() throws Exception {
        ready();
        refused("empty stdin", new byte[0], "REFUSE");
    }
}
