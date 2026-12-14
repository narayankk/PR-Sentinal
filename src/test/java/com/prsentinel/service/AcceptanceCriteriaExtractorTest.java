package com.prsentinel.service;

import com.prsentinel.service.AcceptanceCriteriaExtractor.Result;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AcceptanceCriteriaExtractorTest {

    private final AcceptanceCriteriaExtractor extractor = new AcceptanceCriteriaExtractor();

    // ------------------------------------------------------------------ supported formats

    @Test
    void extractsNumberedCriteriaWithContinuationLinesAndStopsAtNextSection() {
        String description = """
                As a user I want something.

                Acceptance Criteria:
                1. First criterion
                2. Second criterion that
                   continues on the next line
                3. Third criterion

                Notes:
                1. This numbered note is not a criterion.
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).containsExactly(
                "First criterion",
                "Second criterion that continues on the next line",
                "Third criterion");
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void extractsBulletedAndParenthesisNumberedCriteria() {
        String description = """
                Acceptance Criteria:
                - Dash bullet
                * Star bullet
                + Plus bullet
                3) Parenthesis numbering
                """;

        assertThat(extractor.extract(description).criteria())
                .containsExactly("Dash bullet", "Star bullet", "Plus bullet", "Parenthesis numbering");
    }

    @Test
    void extractsMultipleCriteriaInOrder() {
        String description = "Acceptance Criteria:\n1. A\n2. B\n3. C\n4. D\n5. E\n";

        assertThat(extractor.extract(description).criteria()).containsExactly("A", "B", "C", "D", "E");
    }

    @Test
    void headingIsCaseInsensitiveAndColonIsOptional() {
        String description = """
                ACCEPTANCE CRITERIA
                1. Only criterion
                """;

        assertThat(extractor.extract(description).criteria()).containsExactly("Only criterion");
    }

    @Test
    void supportsMarkdownHeadingAndStopsAtNextMarkdownHeading() {
        String description = """
                ## Acceptance Criteria
                - First
                - Second
                ## Technical notes
                - Not a criterion
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).containsExactly("First", "Second");
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void ignoresBlankLinesBetweenItems() {
        String description = "Acceptance Criteria:\n1. First\n\n2. Second\n\n\n3. Third\n";

        assertThat(extractor.extract(description).criteria()).containsExactly("First", "Second", "Third");
    }

    @Test
    void handlesWindowsLineEndings() {
        assertThat(extractor.extract("Acceptance Criteria:\r\n1. First\r\n2. Second\r\n").criteria())
                .containsExactly("First", "Second");
    }

    @Test
    void endsSectionAtNewParagraphAfterBlankLine() {
        String description = """
                Acceptance Criteria:
                1. First
                2. Second

                Decoding follows the public standard.
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).containsExactly("First", "Second");
        assertThat(result.issues()).isEmpty();
    }

    // ------------------------------------------------------------------ B4: nested criteria

    /** Regression test for B4: nested bullets used to become separate criteria (4 instead of 2). */
    @Test
    void keepsNestedBulletsInsideTheirParentCriterion() {
        String description = """
                Acceptance Criteria:
                1. Export product data.
                   - Include product identifier.
                   - Include company prefix.
                2. Validate exported data.
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).containsExactly(
                "Export product data.\n- Include product identifier.\n- Include company prefix.",
                "Validate exported data.");
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void keepsNestedNumberingInsideItsParentCriterionEvenWithoutIndentation() {
        String description = """
                Acceptance Criteria:
                1. Parent
                1.1 First child
                1.2. Second child
                2. Next
                """;

        assertThat(extractor.extract(description).criteria())
                .containsExactly("Parent\n1.1 First child\n1.2. Second child", "Next");
    }

    @Test
    void joinsContinuationLinesOfNestedItems() {
        String description = """
                Acceptance Criteria:
                - Export works
                  * for CSV files that
                    contain headers
                - Import works
                """;

        assertThat(extractor.extract(description).criteria())
                .containsExactly("Export works\n* for CSV files that contain headers", "Import works");
    }

    @Test
    void indentedTopLevelItemsAreNotTreatedAsNested() {
        String description = "Acceptance Criteria:\n  1. First\n  2. Second\n";

        assertThat(extractor.extract(description).criteria()).containsExactly("First", "Second");
    }

    // ------------------------------------------------------------------ B5: no silent truncation

    /** Regression test for B5: an unindented wrapped line used to end the section and drop the rest. */
    @Test
    void joinsUnindentedWrappedLinesAndKeepsFollowingCriteria() {
        String description = """
                Acceptance Criteria:
                1. First criterion that wraps
                onto the next line
                2. Second
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).containsExactly("First criterion that wraps onto the next line", "Second");
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void reportsTextBeforeTheFirstItemInsteadOfDroppingIt() {
        String description = """
                Acceptance Criteria:
                The user must be able to:
                1. Log in
                2. Log out
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).containsExactly("Log in", "Log out");
        assertThat(result.issues()).containsExactly(
                "Text in the 'Acceptance Criteria' section before the first list item was not treated as a "
                        + "criterion: \"The user must be able to:\"");
    }

    // ------------------------------------------------------------------ audit: criteria after the section end

    /** A second section used to be dropped without any issue. */
    @Test
    void reportsSecondAcceptanceCriteriaHeading() {
        String description = """
                Acceptance Criteria:
                1. Export product data.
                2. Validate exported data.

                Acceptance Criteria:
                1. Log every export.
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).containsExactly("Export product data.", "Validate exported data.");
        assertThat(result.issues()).containsExactly(
                "The description contains more than one 'Acceptance Criteria' heading; only the first section was used.");
    }

    /** Numbered criteria after an explanatory paragraph used to be dropped without any issue. */
    @Test
    void reportsNumberedCriteriaAfterAnExplanatoryParagraph() {
        String description = """
                Acceptance Criteria:
                1. Export product data.

                This note explains the export format.
                2. Validate exported data.
                3. Log every export.
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).containsExactly("Export product data.");
        assertThat(result.issues()).containsExactly(
                "Text after the end of the 'Acceptance Criteria' section looks like further criteria and was not "
                        + "included: \"2. Validate exported data.\", \"3. Log every export.\"");
    }

    /** A wrapped line ending with a colon used to end the section, dropping its sub-bullet and later criteria. */
    @Test
    void wrappedLineEndingWithColonKeepsItsSubBulletsAndFollowingCriteria() {
        String description = """
                Acceptance Criteria:
                1. The export file contains
                the following fields:
                   - product identifier
                   - company prefix
                2. Validate exported data.
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).containsExactly(
                "The export file contains the following fields:\n- product identifier\n- company prefix",
                "Validate exported data.");
        assertThat(result.issues()).isEmpty();
    }

    @Test
    void reportsGherkinAsUnsupported() {
        String description = """
                Acceptance Criteria:
                Given a registered user
                When they log in
                Then they see the dashboard
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).isEmpty();
        assertThat(result.issues()).singleElement().asString().startsWith("Gherkin-style criteria (Given/When/Then) are not supported yet");
    }

    @Test
    void reportsJiraWikiMarkupAsUnsupported() {
        String description = """
                h3. Acceptance Criteria
                # First
                # Second
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).isEmpty();
        assertThat(result.issues()).singleElement().asString().contains("Jira wiki markup");
    }

    @Test
    void reportsSectionWithoutListItems() {
        String description = """
                Acceptance Criteria:
                To be defined.
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).isEmpty();
        assertThat(result.issues()).containsExactly(
                "The 'Acceptance Criteria' section contains no numbered or bulleted items.");
    }

    @Test
    void reportsMissingSection() {
        String description = """
                Support needs better logging.
                1. A numbered list that is not acceptance criteria
                """;

        Result result = extractor.extract(description);

        assertThat(result.criteria()).isEmpty();
        assertThat(result.issues()).singleElement().asString().startsWith("No 'Acceptance Criteria' section found.");
    }

    @Test
    void reportsMissingSectionForNullOrBlankDescription() {
        assertThat(extractor.extract(null).criteria()).isEmpty();
        assertThat(extractor.extract(null).issues()).hasSize(1);
        assertThat(extractor.extract("   ").criteria()).isEmpty();
    }
}
