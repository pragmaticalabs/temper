package org.pragmatica.temper.v2.cli.adapter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MainPrintTest {
    @Test
    void underAnAsciiLocale_theTextComesOutAsUtf8() {
        var bytes = new ByteArrayOutputStream();

        Main.print(new PrintStream(bytes, true, StandardCharsets.US_ASCII), "naïve ✓\n");

        assertThat(bytes.toByteArray()).isEqualTo("naïve ✓\n".getBytes(StandardCharsets.UTF_8));
    }
}
