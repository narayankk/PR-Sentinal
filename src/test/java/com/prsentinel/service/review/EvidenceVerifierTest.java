package com.prsentinel.service.review;

import com.prsentinel.dto.review.AiReview.Evidence;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class EvidenceVerifierTest {

    private static final String PATH = "src/main/java/a/Calculator.java";

    private final EvidenceVerifier verifier = new EvidenceVerifier(
            Map.of(PATH, List.of(
                    "package a;",
                    "",
                    "class Calculator {",
                    "    int divide(int a, int b) {",
                    "        return a / b;",
                    "    }",
                    "}")),
            Map.of(PATH, "@@ -4,2 +4,2 @@\n     int divide(int a, int b) {\n-        return b == 0 ? 0 : a / b;\n+        return a / b;\n"));

    @Test
    void verifiesQuotesAndCorrectsLineNumbers() {
        Evidence evidence = verifier.verify(PATH, 1, 1, "return   a / b;");

        assertThat(evidence.verified()).isTrue();
        assertThat(evidence.startLine()).isEqualTo(5);
        assertThat(evidence.endLine()).isEqualTo(5);
    }

    @Test
    void acceptsMultiLineQuotesWithLineNumberPrefixesAndShortenedPaths() {
        Evidence evidence = verifier.verify("Calculator.java", 4, 5, "4: int divide(int a, int b) {\n5:     return a / b;");

        assertThat(evidence.verified()).isTrue();
        assertThat(evidence.filePath()).isEqualTo(PATH);
        assertThat(evidence.startLine()).isEqualTo(4);
        assertThat(evidence.endLine()).isEqualTo(5);
    }

    @Test
    void verifiesRemovedLinesAgainstTheDiff() {
        Evidence evidence = verifier.verify(PATH, 5, 5, "-        return b == 0 ? 0 : a / b;");

        assertThat(evidence.verified()).isTrue();
    }

    @Test
    void rejectsInventedCodeAndUnknownFiles() {
        assertThat(verifier.verify(PATH, 5, 5, "return a % b;").verified()).isFalse();
        assertThat(verifier.verify("src/main/java/a/Other.java", 1, 1, "return a / b;").verified()).isFalse();
        assertThat(verifier.verify(PATH, 5, 5, "  ").verified()).isFalse();
    }
}
