package com.prsentinel.service.codeanalysis;

import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the lines of the new file version that a unified diff touches, so that changes can be mapped to
 * methods of the parsed (new) source.
 *
 * <p>Added lines are reported with their new line number. A removed line has no new line number; the position
 * where it was removed (the next line of the new file) is reported instead. Headers that do not match
 * {@code @@ -a,b +c,d @@} (or contain more than 9-digit numbers) are ignored.
 */
final class ChangedLines {

    private static final Pattern HUNK_HEADER =
            Pattern.compile("^@@ -\\d{1,9}(?:,(\\d{1,9}))? \\+(\\d{1,9})(?:,(\\d{1,9}))? @@.*");

    private ChangedLines() {
    }

    static Set<Integer> of(String diff) {
        Set<Integer> lines = new TreeSet<>();
        if (diff == null || diff.isEmpty()) {
            return lines;
        }
        int oldLinesLeft = 0;
        int newLinesLeft = 0;
        int newLine = 0;
        for (String line : diff.split("\\R")) {
            Matcher header = HUNK_HEADER.matcher(line);
            if (header.matches()) {
                oldLinesLeft = count(header.group(1));
                newLine = Integer.parseInt(header.group(2));
                newLinesLeft = count(header.group(3));
                continue;
            }
            if (oldLinesLeft <= 0 && newLinesLeft <= 0) {
                continue; // outside a hunk
            }
            if (line.startsWith("+")) {
                lines.add(newLine++);
                newLinesLeft--;
            } else if (line.startsWith("-")) {
                lines.add(newLine);
                oldLinesLeft--;
            } else if (!line.startsWith("\\")) { // context line; "\ No newline at end of file" is ignored
                newLine++;
                oldLinesLeft--;
                newLinesLeft--;
            }
        }
        return lines;
    }

    private static int count(String group) {
        return group == null ? 1 : Integer.parseInt(group);
    }
}
