package org.pragmatica.temper.v2.protocol;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.pragmatica.lang.Option;
import org.pragmatica.temper.v2.protocol.json.ProtocolJson;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Repo;

import static org.assertj.core.api.Assertions.assertThat;

/// The repositories an answer lists. A name becomes a directory of the host and an address an argument of git, so both are judged; an address
/// is answered to every reader, so it may carry no password.
class ReposWireTest {
    private static final String URL = "https://github.com/acme/tool.git";

    private static AnswerBody answer(List<Repo> repos) {
        return new AnswerBody(9, Option.none(), List.of(), List.of(), List.of(), List.of(), List.of(), Option.none(), Option.none(), List.of())
            .withRepos(repos);
    }

    private static AnswerBody readBack(AnswerBody answer) {
        var mapper = ProtocolJson.mapper();

        return mapper.readString(mapper.writeAsString(answer).unwrap(), AnswerBody.class).unwrap();
    }

    @Test
    void theList_isReadBack_alsoWhenItIsEmpty() {
        var listed = answer(List.of(Repo.repo("acme/tool", URL), Repo.repo("acme/app", "https://git.example.org:3000/acme/app.git")));

        assertThat(readBack(listed)).isEqualTo(listed);
        assertThat(readBack(answer(List.of())).repos()).isEmpty();
    }

    @Test
    void theList_survivesTheOverbookPercentAndTheSmallSlot() {
        var listed = answer(List.of(Repo.repo("acme/tool", URL)));

        assertThat(listed.withOverbook(Option.some(150)).withSmallSlot(Option.some(true)).repos()).isEqualTo(listed.repos());
    }

    @ParameterizedTest
    @CsvSource({"acme/tool,https://github.com/acme/tool.git", "Acme/t.o_o-l,https://git.example.org:3000/some/where/tool"})
    void aNameAndAnHttpsAddress_areTaken(String name, String url) {
        assertThat(Repo.parsed(name, url).unwrap()).isEqualTo(Repo.repo(name, url));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "tool", "acme/", "/tool", "acme/tool/more", "../tool", "acme/..", "acme/.", "acme/to ol", "-x/tool\n"})
    void aNameThatIsNoDirectoryOwnerName_isRefused(String name) {
        assertThat(Repo.parsed(name, URL).isFailure()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "http://github.com/acme/tool.git", "ssh://git@github.com/acme/tool.git", "file:///etc", "ext::sh -c id", "--upload-pack=id",
                            "https://user:secret@github.com/acme/tool.git", "https://github.com/acme/tool.git?token=x", "https://github.com/", "https://github.com/a\nb"})
    void anAddressThatIsNotPlainHttps_isRefused(String url) {
        assertThat(Repo.parsed("acme/tool", url).isFailure()).isTrue();
    }
}
