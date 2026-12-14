package com.prsentinel.service;

import com.prsentinel.model.JiraKeyMatch;
import com.prsentinel.model.JiraKeySource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Plain unit test: no Spring context needed. */
class JiraTicketExtractorTest {

    /** No allow-list configured: any project key is accepted except known technical prefixes. */
    private final JiraTicketExtractor extractor = new JiraTicketExtractor("");

    @Test
    void extractsKeyFromSourceBranch() {
        List<JiraKeyMatch> keys = extractor.extract("feature/DEMO-1001-epc-decoding", "Add EPC decoding", null);

        assertThat(keys).containsExactly(new JiraKeyMatch("DEMO-1001", JiraKeySource.SOURCE_BRANCH));
    }

    @Test
    void extractsKeyFromTitleWhenBranchHasNone() {
        List<JiraKeyMatch> keys = extractor.extract("bugfix/ignore-empty-reads", "DEMO-1002 Ignore empty reads", "No key here");

        assertThat(keys).containsExactly(new JiraKeyMatch("DEMO-1002", JiraKeySource.TITLE));
    }

    @Test
    void extractsKeyFromDescriptionWhenBranchAndTitleHaveNone() {
        List<JiraKeyMatch> keys = extractor.extract("chore/logging", "Improve logging", "Implements DEMO-1003.");

        assertThat(keys).containsExactly(new JiraKeyMatch("DEMO-1003", JiraKeySource.DESCRIPTION));
    }

    @Test
    void returnsEmptyListWhenNoKeyIsPresent() {
        assertThat(extractor.extract("refactor/cleanup", "Clean up utilities", "No ticket for this one.")).isEmpty();
    }

    @Test
    void handlesNullAndBlankInput() {
        assertThat(extractor.extract(null, "  ", null)).isEmpty();
    }

    @Test
    void appliesPrecedenceBranchThenTitleThenDescription() {
        List<JiraKeyMatch> keys = extractor.extract(
                "feature/DEMO-1-branch-key",
                "DEMO-2: title key",
                "Relates to DEMO-3 and DEMO-1");

        // DEMO-1 appears again in the description but keeps its first (highest precedence) source.
        assertThat(keys).containsExactly(
                new JiraKeyMatch("DEMO-1", JiraKeySource.SOURCE_BRANCH),
                new JiraKeyMatch("DEMO-2", JiraKeySource.TITLE),
                new JiraKeyMatch("DEMO-3", JiraKeySource.DESCRIPTION));
    }

    @Test
    void keepsLeftToRightOrderWithinOneText() {
        List<JiraKeyMatch> keys = extractor.extract(null, "ABC-20 and ABC-10", null);

        assertThat(keys).extracting(JiraKeyMatch::key).containsExactly("ABC-20", "ABC-10");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "DEMO-1001",
            "[DEMO-1001] Fix decoding",
            "(DEMO-1001)",
            "DEMO-1001: Fix decoding",
            "feature/DEMO-1001_epc",
            "fix DEMO-1001."})
    void recognisesKeyInCommonSurroundings(String text) {
        assertThat(extractor.extract(null, text, null)).extracting(JiraKeyMatch::key).containsExactly("DEMO-1001");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MY_PROJ-7", "AB2-15"})
    void recognisesProjectKeysWithDigitsAndUnderscores(String key) {
        assertThat(extractor.extract(null, key, null)).extracting(JiraKeyMatch::key).containsExactly(key);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Use UTF-8 everywhere",
            "Hash with SHA-256",
            "Dates in ISO-8601 format",
            "Enable TLS-13 only",          // technical prefix
            "demo-1001 lowercase",         // keys are uppercase
            "DEMO-0123",                    // issue numbers never start with 0
            "XDEMO-1A",                     // glued to letters
            "A-1",                         // project key needs at least 2 characters
            "DEMO-",                        // no number
            "version 1.2-3"})
    void ignoresStringsThatAreNotJiraKeys(String text) {
        assertThat(extractor.extract(null, text, null)).isEmpty();
    }

    @Test
    void withoutAllowListKeyShapedTechnicalTermsCanStillMatch() {
        // Documents the limitation that the allow-list solves.
        assertThat(extractor.extract(null, "Add SGTIN-96 decoding", null))
                .extracting(JiraKeyMatch::key).containsExactly("SGTIN-96");
    }

    @Test
    void allowListAcceptsOnlyConfiguredProjects() {
        JiraTicketExtractor restricted = new JiraTicketExtractor(" demo , SAMPLE ");

        List<JiraKeyMatch> keys = restricted.extract(
                "feature/DEMO-1001-epc", "Add SGTIN-96 decoding (ABC-5)", "Relates to SAMPLE-7");

        assertThat(keys).extracting(JiraKeyMatch::key).containsExactly("DEMO-1001", "SAMPLE-7");
    }
}
