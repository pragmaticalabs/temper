package org.pragmatica.temper.v2.temperd.fleet;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// What the operator set centrally, as the submit role reads it: the repository list and the memory limit of a host.
class CentralSettingsServedHttpTest extends FleetTestBase {
    @Test
    void theRepositories_areServedInTheOrderOfTheirNames() throws Exception {
        assertThat(json(get("/api/v1/repos", SUBMIT_KEY).body())).isEmpty();

        sql("INSERT INTO repos(name, url) VALUES ('b/b', 'https://github.com/b/b.git'), ('A/a', 'https://github.com/A/a.git')");
        var served = json(get("/api/v1/repos", SUBMIT_KEY).body());

        assertThat(served).hasSize(2);
        assertThat(served.get(0).path("name").asString()).isEqualTo("A/a");
        assertThat(served.get(1).path("url").asString()).isEqualTo("https://github.com/b/b.git");
    }

    @Test
    void theMemoryLimit_isServedOnlyWhereOneIsSet() throws Exception {
        insertHost("h1", 1, 100);
        assertThat(absent(host("h1"), "memory_limit")).isTrue();

        sql("UPDATE hosts SET memory_limit = 5");
        assertThat(host("h1").path("memory_limit").asLong()).isEqualTo(5);
    }
}
