package org.pragmatica.temper.v2.temperd.admin;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.pragmatica.temper.v2.protocol.poll.AnswerBody.Repo;
import org.pragmatica.temper.v2.protocol.poll.PollBody;

import static org.assertj.core.api.Assertions.assertThat;

/// `temper admin repo add|remove`: the list lives in the controller, and every answer to a poll carries it.
class RepoActHttpTest extends AdminTestBase {
    private static final String LISTED = "SELECT coalesce(string_agg(name || ' ' || url, ';' ORDER BY lower(name)), '') FROM repos";
    private static final String ACTS = "SELECT coalesce(string_agg(verb || '|' || target || '|' || key_name || '|' || cause, ';' ORDER BY acted_at), '') FROM admin_acts";
    private static final String URL = "https://github.com/acme/tool.git";

    private int add(String name, String url, String key) throws Exception {
        return admin("/api/v1/admin/repos/add?name=" + encoded(name) + "&url=" + encoded(url) + "&cause=ours", key).statusCode();
    }

    private int remove(String name) throws Exception {
        return admin("/api/v1/admin/repos/remove?name=" + encoded(name) + "&cause=ours", OPS_KEY).statusCode();
    }

    private static String encoded(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    @Test
    void anAddedRepository_isLogged_andAnsweredToEveryHost_untilItIsRemoved() throws Exception {
        insertHost(HOST_A, "ACTIVE", 1);

        assertThat(add("acme/tool", URL, OPS_KEY)).isEqualTo(200);
        assertThat(query(ACTS)).isEqualTo("repo-add|acme/tool " + URL + "|" + OPS + "|ours");
        assertThat(answer(poll(HOST_A, poll(1, List.of()))).repos()).containsExactly(Repo.repo("acme/tool", URL));

        assertThat(remove("acme/tool")).isEqualTo(200);
        assertThat(answer(poll(HOST_A, poll(1, List.of()))).repos()).isEmpty();
    }

    @Test
    void aNameInAnotherCase_isTheSameRepository() throws Exception {
        assertThat(add("acme/tool", URL, OPS_KEY)).isEqualTo(200);
        assertThat(add("Acme/Tool", URL, OPS_KEY)).isEqualTo(200);

        assertThat(query(LISTED)).isEqualTo("Acme/Tool " + URL);
        assertThat(remove("ACME/TOOL")).isEqualTo(200);
        assertThat(query(LISTED)).isEmpty();
    }

    @Test
    void moreThanAPollCanReport_areRefused_andTheListStays() throws Exception {
        sql("INSERT INTO repos(name, url) SELECT 'acme/r' || n, 'https://github.com/acme/r' || n FROM generate_series(1, "
            + PollBody.MAX_MIRRORS + ") n");

        assertThat(add("acme/tool", URL, OPS_KEY)).isEqualTo(400);
        assertThat(query("SELECT count(*) FROM repos WHERE name = 'acme/tool'")).isEqualTo("0");
        assertThat(query(ACTS)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"acme/..,https://github.com/acme/tool.git", "tool,https://github.com/acme/tool.git", "acme/tool,http://github.com/acme/tool.git",
                "acme/tool,https://user:secret@github.com/acme/tool.git", "acme/tool,/etc"})
    void aBadNameOrAddress_isRefused(String name, String url) throws Exception {
        assertThat(add(name, url, OPS_KEY)).isEqualTo(400);
        assertThat(query(LISTED)).isEmpty();
    }

    @Test
    void removingWhatIsNotListed_is404_andASubmitKeyIsForbidden() throws Exception {
        assertThat(remove("acme/tool")).isEqualTo(404);
        assertThat(add("acme/tool", URL, SUBMIT_KEY)).isEqualTo(403);
        assertThat(query(LISTED)).isEmpty();
    }
}
