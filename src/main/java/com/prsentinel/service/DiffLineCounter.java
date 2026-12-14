package com.prsentinel.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Counts added and removed lines in a unified diff.
 *
 * <p>A unified diff consists of optional file metadata ({@code diff --git ...}, {@code --- a/File.java},
 * {@code +++ b/File.java}) followed by hunks. Each hunk starts with a header such as
 * {@code @@ -14,8 +17,10 @@}, meaning "8 lines of the old file and 10 lines of the new file follow".
 *
 * <p>Only lines <em>inside</em> a hunk are counted. The header's line counts tell us exactly where a hunk
 * ends, so metadata like {@code --- a/File.java} (which can only appear outside a hunk) is never counted,
 * while content that merely starts with {@code --} or {@code ++} (a removed SQL comment, an added
 * {@code ++i;}) is counted correctly.
 */
public final class DiffLineCounter {

    /** "@@ -oldStart[,oldCount] +newStart[,newCount] @@ optional text". A missing count means 1. */
    private static final Pattern HUNK_HEADER = Pattern.compile("^@@ -\\d+(?:,(\\d+))? \\+\\d+(?:,(\\d+))? @@.*");

    /** Result of counting one diff. */
    public record Counts(int added, int removed) {
    }

    private DiffLineCounter() {
    }

    public static Counts count(String diff) {
        if (diff == null || diff.isEmpty()) {
            return new Counts(0, 0);
        }

        int added = 0;
        int removed = 0;
        int oldLinesLeft = 0;   // lines of the old file still expected in the current hunk
        int newLinesLeft = 0;   // lines of the new file still expected in the current hunk

        for (String line : diff.split("\\R")) {
            Matcher hunkHeader = HUNK_HEADER.matcher(line);
            if (hunkHeader.matches()) {
                oldLinesLeft = lineCount(hunkHeader.group(1));
                newLinesLeft = lineCount(hunkHeader.group(2));
                continue;
            }
            if (oldLinesLeft <= 0 && newLinesLeft <= 0) {
                continue; // outside a hunk: file metadata such as "--- a/File.java"
            }

            if (line.startsWith("+")) {
                added++;
                newLinesLeft--;
            } else if (line.startsWith("-")) {
                removed++;
                oldLinesLeft--;
            } else if (!line.startsWith("\\")) {
                // Context line (" text", or "" when trailing whitespace was stripped). Belongs to both files.
                // Lines starting with "\" ("\ No newline at end of file") belong to neither.
                oldLinesLeft--;
                newLinesLeft--;
            }
        }
        return new Counts(added, removed);
    }

    private static int lineCount(String group) {
        return group == null ? 1 : Integer.parseInt(group);
    }
}
