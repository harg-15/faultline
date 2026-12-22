package com.faultline.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class LogCleanerTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            login password=hunter22 ok              | login password=[hidden] ok
            {"apiKey": "abc123", "id": 5}           | {"apiKey": "[hidden]", "id": 5}
            Authorization: Bearer abc.def.ghi next  | Authorization: [hidden] next
            sent Bearer abcdefgh1234 now            | sent Bearer [hidden] now
            mail to asha@example.co.in failed       | mail to [email] failed
            Connection timed out after 500ms        | Connection timed out after 500ms
            """)
    void hidesSecretsAndKeepsTheRest(String in, String out) {
        assertThat(LogCleaner.clean(in)).isEqualTo(out);
    }

    @Test
    void staysFastOnHugeInput() {
        String huge = "a".repeat(60_000);
        long start = System.nanoTime();
        assertThat(LogCleaner.clean(huge)).isEqualTo(huge);
        assertThat(System.nanoTime() - start).isLessThan(2_000_000_000L);
    }
}
