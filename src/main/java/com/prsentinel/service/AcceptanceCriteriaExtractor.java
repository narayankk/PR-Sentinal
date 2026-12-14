package com.prsentinel.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts acceptance criteria from a Jira description (rule-based, no AI).
 *
 * <h2>Supported format</h2>
 * <pre>
 * Acceptance Criteria:              (or "## Acceptance Criteria"; case-insensitive, colon optional)
 * 1. Export product data.           top-level item: "1." "1)" "-" "*" "+" or "•"
 *    - Include product identifier.  nested item (more indented): kept inside its parent criterion
 * 1.1 Include company prefix.       nested numbering: kept inside its parent criterion
 * 2. Validate exported data that    wrapped line (indented or not): joined to the current criterion
 * spans two lines.
 *
 * Notes:                            the section ends at a heading ("Notes:", "## Notes")
 * </pre>
 * The section ends at:
 * <ul>
 *   <li>a Markdown or wiki heading ({@code ## Notes}, {@code h3. Notes}) or a second "Acceptance Criteria"
 *       heading;</li>
 *   <li>a short non-indented line ending with a colon ({@code Notes:}), once at least one criterion was found
 *       (before that, such a line is an introduction such as "The user must be able to:"); except when it
 *       directly continues a criterion and is followed by a nested item, which makes it a wrapped line;</li>
 *   <li>a non-indented, non-list line that follows a blank line (a new paragraph).</li>
 * </ul>
 *
 * <h2>Reported problems</h2>
 * Problems are returned in {@link Result#issues()}:
 * no section, a section without list items, text before the first list item,
 * Gherkin (Given/When/Then) criteria and Jira wiki markup ({@code h3. Acceptance Criteria}),
 * the last two being not supported yet. Because the end of the section is a heuristic, text after it is checked
 * for a second "Acceptance Criteria" heading and for list items that look like further criteria
 * (see {@link #checkTextAfterSection}); those are reported, not extracted.
 */
@Component
public class AcceptanceCriteriaExtractor {

    /** "Acceptance Criteria", optionally as a Markdown heading ("## ...") and/or with a trailing colon. */
    private static final Pattern HEADING =
            Pattern.compile("^\\s*(?:#{1,6}\\s*)?acceptance criteria\\s*:?\\s*$", Pattern.CASE_INSENSITIVE);

    /** Jira wiki markup heading, e.g. "h3. Acceptance Criteria". Detected so it can be reported as unsupported. */
    private static final Pattern WIKI_HEADING =
            Pattern.compile("^\\s*h[1-6]\\.\\s*acceptance criteria\\s*:?\\s*$", Pattern.CASE_INSENSITIVE);

    /**
     * A list item. Group 1: indentation, group 2: marker, group 3: text.
     * The multi-level number alternative ("1.1", "2.3.1.") must come first.
     */
    private static final Pattern LIST_ITEM =
            Pattern.compile("^(\\s*)(\\d+(?:\\.\\d+)+\\.?|\\d+[.)]|[-*+•])\\s+(\\S.*)$");

    private static final Pattern MULTI_LEVEL_NUMBER = Pattern.compile("\\d+(?:\\.\\d+)+\\.?");

    /** A single-level number marker "N." or "N)". Group 1 is the number (at most 9 digits, fits an int). */
    private static final Pattern SIMPLE_NUMBER = Pattern.compile("(\\d{1,9})[.)]");

    /** A Markdown or Jira wiki heading ("## Notes", "h3. Notes"). Always ends the section. */
    private static final Pattern MARKUP_HEADING = Pattern.compile("^(?:#{1,6}|h[1-6]\\.)\\s.*");

    /**
     * A short, non-indented line ending with a colon ("Notes:", "Out of scope:"). Ends the section once at least
     * one criterion was found; before that it is treated as an introduction ("The user must be able to:").
     */
    private static final Pattern COLON_HEADING = Pattern.compile("^\\S.{0,60}:\\s*$");

    private static final Pattern GHERKIN_STEP =
            Pattern.compile("^\\s*(?:Given|When|Then|And|But|Scenario|Scenario Outline)\\b.*", Pattern.CASE_INSENSITIVE);

    /**
     * @param criteria criterion texts in original order; nested items are kept on separate lines
     *                 inside their parent text
     * @param issues   human-readable problems; an empty criteria list always has at least one issue
     */
    public record Result(List<String> criteria, List<String> issues) {
    }

    /**
     * @param description Jira description, may be null
     */
    public Result extract(String description) {
        String[] lines = description == null ? new String[0] : description.split("\\R");

        int headingIndex = findHeading(lines);
        if (headingIndex < 0) {
            boolean usesWikiMarkup = Arrays.stream(lines).anyMatch(line -> WIKI_HEADING.matcher(line).matches());
            return new Result(List.of(), List.of(usesWikiMarkup
                    ? "The acceptance criteria use Jira wiki markup (h3. Acceptance Criteria), which is not supported yet."
                    : "No 'Acceptance Criteria' section found. Expected a line 'Acceptance Criteria:' "
                            + "followed by numbered or bulleted items."));
        }
        return parseSection(lines, headingIndex + 1);
    }

    private static int findHeading(String[] lines) {
        for (int i = 0; i < lines.length; i++) {
            if (HEADING.matcher(lines[i]).matches()) {
                return i;
            }
        }
        return -1;
    }

    private Result parseSection(String[] lines, int start) {
        List<StringBuilder> criteria = new ArrayList<>();
        List<String> textBeforeFirstItem = new ArrayList<>();
        int topLevelIndent = -1;          // indentation of the first list item
        int lastTopLevelNumber = -1;      // number of the last "N." / "N)" criterion, -1 if not numbered
        boolean previousLineBlank = false;
        int sectionEnd = lines.length;    // index of the line that ended the section
        boolean endedByParagraph = false;

        for (int i = start; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank()) {
                previousLineBlank = true;
                continue;
            }

            Matcher item = LIST_ITEM.matcher(line);
            if (item.matches()) {
                int indent = item.group(1).length();
                boolean nested = !criteria.isEmpty()
                        && (indent > topLevelIndent || MULTI_LEVEL_NUMBER.matcher(item.group(2)).matches());
                if (nested) {
                    // Keep the nested item (with its marker) as its own line inside the parent criterion.
                    last(criteria).append('\n').append(item.group(2)).append(' ').append(item.group(3).trim());
                } else {
                    criteria.add(new StringBuilder(item.group(3).trim()));
                    lastTopLevelNumber = numberOf(item.group(2));
                    if (topLevelIndent < 0) {
                        topLevelIndent = indent;
                    }
                }
            } else {
                boolean indented = Character.isWhitespace(line.charAt(0));
                boolean newParagraph = previousLineBlank && !indented;
                boolean collectedSomething = !criteria.isEmpty() || !textBeforeFirstItem.isEmpty();
                boolean heading = MARKUP_HEADING.matcher(line).matches()
                        || HEADING.matcher(line).matches() // a second "Acceptance Criteria" heading
                        || (!criteria.isEmpty() && COLON_HEADING.matcher(line).matches()
                            && !introducesNestedItems(lines, i, previousLineBlank, topLevelIndent));
                if (heading || (newParagraph && collectedSomething)) {
                    sectionEnd = i;
                    endedByParagraph = !heading;
                    break; // the section has ended
                }
                if (criteria.isEmpty()) {
                    textBeforeFirstItem.add(line.trim());
                } else {
                    last(criteria).append(' ').append(line.trim()); // wrapped line
                }
            }
            previousLineBlank = false;
        }

        List<String> issues = new ArrayList<>(describeIssues(criteria.isEmpty(), textBeforeFirstItem));
        issues.addAll(checkTextAfterSection(lines, sectionEnd, endedByParagraph, lastTopLevelNumber));
        return new Result(criteria.stream().map(StringBuilder::toString).toList(), List.copyOf(issues));
    }

    /**
     * The section end is detected heuristically, so the rest of the description is checked for content that
     * looks like more acceptance criteria. Such content is not extracted (its meaning is uncertain), but it is
     * reported so that criteria are never omitted without a warning:
     * <ul>
     *   <li>another "Acceptance Criteria" heading;</li>
     *   <li>numbered items that continue the numbering of the criteria (e.g. "2." after criterion "1.");</li>
     *   <li>list items after a section that ended at a plain paragraph (not at a heading), up to the next heading.</li>
     * </ul>
     * List items under a later heading ("Notes:", "## Design") that start their own numbering are not reported.
     */
    private static List<String> checkTextAfterSection(String[] lines, int sectionEnd,
                                                      boolean endedByParagraph, int lastTopLevelNumber) {
        boolean anotherHeading = false;
        Set<String> possiblyOmitted = new LinkedHashSet<>();
        int expectedNumber = lastTopLevelNumber < 0 ? -1 : lastTopLevelNumber + 1;
        boolean insideEndingParagraph = endedByParagraph;

        for (int i = sectionEnd; i < lines.length; i++) {
            String line = lines[i];
            if (HEADING.matcher(line).matches()) {
                anotherHeading = true;
                continue;
            }
            if (i > sectionEnd && (MARKUP_HEADING.matcher(line).matches() || COLON_HEADING.matcher(line).matches())) {
                insideEndingParagraph = false; // a new, explicitly titled section starts here
            }
            Matcher item = LIST_ITEM.matcher(line);
            if (!item.matches()) {
                continue;
            }
            if (insideEndingParagraph) {
                possiblyOmitted.add(line.trim());
            }
            if (expectedNumber > 0 && numberOf(item.group(2)) == expectedNumber) {
                possiblyOmitted.add(line.trim());
                expectedNumber++;
            }
        }

        List<String> issues = new ArrayList<>();
        if (anotherHeading) {
            issues.add("The description contains more than one 'Acceptance Criteria' heading; "
                    + "only the first section was used.");
        }
        if (!possiblyOmitted.isEmpty()) {
            issues.add("Text after the end of the 'Acceptance Criteria' section looks like further criteria and "
                    + "was not included: \"" + String.join("\", \"", possiblyOmitted) + "\"");
        }
        return issues;
    }

    /**
     * A line ending with a colon that directly continues a criterion (no blank line before it) and is followed by
     * a nested list item is a wrapped line introducing sub-items ("1. The export contains" / "the following
     * fields:" / "   - id"), not a new section title.
     */
    private static boolean introducesNestedItems(String[] lines, int index, boolean previousLineBlank,
                                                 int topLevelIndent) {
        if (previousLineBlank) {
            return false;
        }
        for (int j = index + 1; j < lines.length; j++) {
            if (lines[j].isBlank()) {
                continue;
            }
            Matcher next = LIST_ITEM.matcher(lines[j]);
            return next.matches() && (next.group(1).length() > topLevelIndent
                    || MULTI_LEVEL_NUMBER.matcher(next.group(2)).matches());
        }
        return false;
    }

    /** Number of a "N." / "N)" marker, or -1 for bullets and multi-level numbers. */
    private static int numberOf(String marker) {
        Matcher number = SIMPLE_NUMBER.matcher(marker);
        return number.matches() ? Integer.parseInt(number.group(1)) : -1;
    }

    private static List<String> describeIssues(boolean noCriteria, List<String> textBeforeFirstItem) {
        boolean gherkin = textBeforeFirstItem.stream().anyMatch(text -> GHERKIN_STEP.matcher(text).matches());
        List<String> issues = new ArrayList<>();
        if (noCriteria) {
            issues.add(gherkin
                    ? "Gherkin-style criteria (Given/When/Then) are not supported yet; "
                            + "write each criterion as a numbered or bulleted item."
                    : "The 'Acceptance Criteria' section contains no numbered or bulleted items.");
        } else if (!textBeforeFirstItem.isEmpty()) {
            issues.add("Text in the 'Acceptance Criteria' section before the first list item was not treated "
                    + "as a criterion: \"" + String.join(" ", textBeforeFirstItem) + "\"");
        }
        return List.copyOf(issues);
    }

    private static StringBuilder last(List<StringBuilder> criteria) {
        return criteria.get(criteria.size() - 1);
    }
}
