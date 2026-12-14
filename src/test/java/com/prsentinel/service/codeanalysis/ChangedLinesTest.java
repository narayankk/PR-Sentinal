package com.prsentinel.service.codeanalysis;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ChangedLinesTest {

    @Test
    void reportsNewLineNumbersOfAddedLinesAndPositionsOfRemovedLines() {
        String diff = """
                @@ -10,3 +10,4 @@ class Foo {
                 context 10
                -removed (was 11)
                +added 11
                +added 12
                 context 13
                @@ -40 +41 @@
                --- removed comment
                +++i;
                """;

        assertThat(ChangedLines.of(diff)).containsExactly(11, 12, 41);
    }

    @Test
    void ignoresHeadersOutsideHunksAndMalformedHeaders() {
        assertThat(ChangedLines.of("--- a/Foo.java\n+++ b/Foo.java\n@@ -1 +1 @@\n-a\n+b\n")).containsExactly(1);
        assertThat(ChangedLines.of("@@ -1,99999999999 +1 @@\n+a\n")).isEmpty();
        assertThat(ChangedLines.of(null)).isEmpty();
    }
}
