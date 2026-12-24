package org.pragmatica.temper.v2.cli.adapter;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// C-T-MEMBOOK am1 item 1: a build with an own-limit kill AND a counted failed test is not repeated, so its one line names both.
class OwnKillBesideFailedTestTest {
    private static final String BODY = """
        {"id":"t10000000000","state":"INGESTED","verdict":"FAILED(oom)","cause":"oom-own","spec":{"kind":"build"},
         "record":{"rc":1,"counts":{"surefire":{"testcases":3,"failed":1,"skipped":0}},
                   "summary":{"failure_details":[{"class_name":"a.b.SomeTest","method":"fails"}],"failures_total":1}}}
        """;

    @Test
    void theLineNamesTheKillAndTheFailedTest() {
        assertThat(BriefLine.brief(BODY).unwrap()).contains("FAILED(oom)(oom-own)", "sf 3/1/0", "SomeTest#fails");
    }
}
