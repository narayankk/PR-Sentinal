package com.prsentinel.service;

import com.prsentinel.service.DiffLineCounter.Counts;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DiffLineCounterTest {

    @Test
    void countsAddedAndRemovedLinesOfASimpleHunk() {
        String diff = "@@ -1,2 +1,2 @@\n-a\n+b\n c\n";

        assertThat(DiffLineCounter.count(diff)).isEqualTo(new Counts(1, 1));
    }

    /** Regression test for B1: content lines starting with "--" or "++" were skipped as if they were file headers. */
    @Test
    void countsContentLinesThatStartWithDoubleMinusOrDoublePlus() {
        String diff = """
                @@ -1,3 +1,3 @@
                --- SQL comment that was removed
                -SELECT 1;
                +++counter;
                +SELECT 2;
                 unchanged
                """;

        assertThat(DiffLineCounter.count(diff)).isEqualTo(new Counts(2, 2));
    }

    @Test
    void countsRemovedYamlDocumentSeparator() {
        // The removed line "---" becomes "----" in the diff.
        String diff = "@@ -1,2 +1,1 @@\n----\n key: value\n";

        assertThat(DiffLineCounter.count(diff)).isEqualTo(new Counts(0, 1));
    }

    @Test
    void ignoresFileHeadersBeforeTheFirstHunk() {
        String diff = """
                diff --git a/A.java b/A.java
                index 83db48f..bf269f4 100644
                --- a/A.java
                +++ b/A.java
                @@ -1,2 +1,3 @@
                -old
                +new
                +newer
                 context
                """;

        assertThat(DiffLineCounter.count(diff)).isEqualTo(new Counts(2, 1));
    }

    @Test
    void ignoresFileHeadersBetweenHunksOfConcatenatedDiffs() {
        String diff = """
                --- a/A.java
                +++ b/A.java
                @@ -1 +1 @@
                -a
                +b
                --- a/B.java
                +++ b/B.java
                @@ -5,2 +5,2 @@
                 keep
                -c
                +d
                """;

        assertThat(DiffLineCounter.count(diff)).isEqualTo(new Counts(2, 2));
    }

    @Test
    void handlesMultipleHunksAndNoNewlineMarker() {
        String diff = """
                @@ -1,2 +1,2 @@
                 first
                -second
                +second changed
                @@ -10,1 +10,2 @@
                 tenth
                +eleventh
                \\ No newline at end of file
                """;

        assertThat(DiffLineCounter.count(diff)).isEqualTo(new Counts(2, 1));
    }

    @Test
    void handlesAddedAndDeletedFiles() {
        assertThat(DiffLineCounter.count("@@ -0,0 +1,2 @@\n+a\n+b\n")).isEqualTo(new Counts(2, 0));
        assertThat(DiffLineCounter.count("@@ -1,2 +0,0 @@\n-a\n-b\n")).isEqualTo(new Counts(0, 2));
    }

    @Test
    void returnsZeroForNullOrEmptyDiff() {
        assertThat(DiffLineCounter.count(null)).isEqualTo(new Counts(0, 0));
        assertThat(DiffLineCounter.count("")).isEqualTo(new Counts(0, 0));
    }
}
