package com.prsentinel.service.review;

import com.prsentinel.dto.review.AiReview.Evidence;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Checks that evidence quoted by the model really exists, so that findings are grounded in the code.
 *
 * <p>A quote is verified when its text (whitespace-insensitive) occurs in the source file it names, or in that
 * file's diff. Line numbers given by the model are not trusted: when the quote is found in the source, the
 * evidence gets the actual line numbers (the occurrence nearest to the given line). A shortened path
 * ({@code ProductService.java}) is accepted when it matches exactly one known file.
 */
final class EvidenceVerifier {

    private static final Pattern LINE_NUMBER_PREFIX = Pattern.compile("^\\s*\\d+:\\s?");
    private static final Pattern DIFF_MARKER = Pattern.compile("^[+\\- ]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final Map<String, List<String>> sourceLinesByPath;
    private final Map<String, String> diffByPath;

    /**
     * @param sourceLinesByPath source files shown to the model (line 1 = index 0)
     * @param diffByPath        diffs shown to the model
     */
    EvidenceVerifier(Map<String, List<String>> sourceLinesByPath, Map<String, String> diffByPath) {
        this.sourceLinesByPath = sourceLinesByPath;
        this.diffByPath = diffByPath;
    }

    Evidence verify(String filePath, Integer startLine, Integer endLine, String snippet) {
        Integer start = positive(startLine);
        Integer end = positive(endLine);
        String path = resolvePath(filePath);
        String quote = snippet == null ? "" : snippet;
        if (path == null || quote.isBlank()) {
            return new Evidence(filePath, start, end, quote, false);
        }

        List<String> source = sourceLinesByPath.get(path);
        if (source != null) {
            int[] found = find(source, withoutLineNumbers(quote), start);
            if (found == null) {
                found = find(source, withoutDiffMarkers(withoutLineNumbers(quote)), start);
            }
            if (found != null) {
                return new Evidence(path, found[0], found[1], quote, true);
            }
        }
        String diff = diffByPath.get(path);
        if (diff != null) {
            List<String> diffLines = diff.lines().map(line -> DIFF_MARKER.matcher(line).replaceFirst("")).toList();
            if (find(diffLines, withoutDiffMarkers(withoutLineNumbers(quote)), null) != null) {
                return new Evidence(path, start, end, quote, true); // e.g. a removed line: no new line number
            }
        }
        return new Evidence(path, start, end, quote, false);
    }

    /** Exact path, or the single known path ending with the given (shortened) path. */
    private String resolvePath(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return null;
        }
        String given = filePath.trim().replace('\\', '/');
        if (sourceLinesByPath.containsKey(given) || diffByPath.containsKey(given)) {
            return given;
        }
        List<String> matches = new ArrayList<>();
        for (String known : allPaths()) {
            if (known.endsWith("/" + given)) {
                matches.add(known);
            }
        }
        return matches.size() == 1 ? matches.get(0) : null;
    }

    private List<String> allPaths() {
        List<String> paths = new ArrayList<>(sourceLinesByPath.keySet());
        diffByPath.keySet().stream().filter(path -> !paths.contains(path)).forEach(paths::add);
        return paths;
    }

    /**
     * Finds the quote in the lines, ignoring whitespace differences and line breaks.
     *
     * @return {first line, last line} (1-based) of the occurrence nearest to {@code nearLine}, or null
     */
    private static int[] find(List<String> lines, String quote, Integer nearLine) {
        String needle = normalize(quote);
        if (needle.isEmpty()) {
            return null;
        }
        // Join normalized lines with single spaces and remember where each line starts.
        StringBuilder text = new StringBuilder();
        int[] lineStart = new int[lines.size()];
        for (int i = 0; i < lines.size(); i++) {
            String line = normalize(lines.get(i));
            if (!line.isEmpty() && !text.isEmpty()) {
                text.append(' '); // blank lines add nothing, so quotes may span them
            }
            lineStart[i] = text.length();
            text.append(line);
        }

        int[] best = null;
        for (int offset = text.indexOf(needle); offset >= 0; offset = text.indexOf(needle, offset + 1)) {
            int first = lineAt(lineStart, offset) + 1;
            int last = lineAt(lineStart, offset + needle.length() - 1) + 1;
            if (best == null || (nearLine != null && Math.abs(first - nearLine) < Math.abs(best[0] - nearLine))) {
                best = new int[] {first, last};
            }
        }
        return best;
    }

    private static int lineAt(int[] lineStart, int offset) {
        int line = 0;
        while (line + 1 < lineStart.length && lineStart[line + 1] <= offset) {
            line++;
        }
        return line;
    }

    private static String withoutLineNumbers(String quote) {
        return String.join("\n", quote.lines().map(line -> LINE_NUMBER_PREFIX.matcher(line).replaceFirst("")).toList());
    }

    private static String withoutDiffMarkers(String quote) {
        return String.join("\n", quote.lines().map(line -> DIFF_MARKER.matcher(line).replaceFirst("")).toList());
    }

    private static String normalize(String text) {
        return WHITESPACE.matcher(text).replaceAll(" ").trim();
    }

    private static Integer positive(Integer line) {
        return line == null || line <= 0 ? null : line;
    }
}
