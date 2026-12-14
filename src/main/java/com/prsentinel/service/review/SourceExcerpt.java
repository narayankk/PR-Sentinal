package com.prsentinel.service.review;

import com.prsentinel.dto.codeanalysis.ClassAnalysis;
import com.prsentinel.dto.codeanalysis.JavaFileAnalysis;
import com.prsentinel.dto.codeanalysis.MethodAnalysis;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * A shortened, line-numbered view of a Java source file for the review prompt, so that more of the relevant code
 * fits into the model's context.
 *
 * <p>Kept: the declarations outside method bodies (class header, fields, nested types) and the bodies of the
 * relevant methods. Left out: the bodies of all other methods, comments, blank lines, and package and import
 * statements. Kept lines keep their real line numbers; a {@code ...} line marks where code was left out.
 */
final class SourceExcerpt {

    static final String GAP = "...";

    /** Decides whether a method of a class is relevant for the review. */
    @FunctionalInterface
    interface Relevance {
        boolean test(ClassAnalysis type, MethodAnalysis method);
    }

    private SourceExcerpt() {
    }

    /**
     * @param analysis the parsed file (method line ranges); must be {@code parsed}
     * @param lines    the file's lines (line 1 = index 0)
     * @return the excerpt, each kept line prefixed with its line number
     */
    static String render(JavaFileAnalysis analysis, List<String> lines, Relevance relevance) {
        Set<Integer> keep = new TreeSet<>();
        for (int line = 1; line <= lines.size(); line++) {
            keep.add(line);
        }
        for (ClassAnalysis type : analysis.classes()) {
            for (MethodAnalysis method : type.methods()) {
                if (!relevance.test(type, method)) {
                    // keep annotations, signature and closing brace, so the model still sees which methods exist
                    int bodyStart = bodyStartLine(method, lines);
                    for (int line = bodyStart + 1; line < method.endLine(); line++) {
                        keep.remove(line);
                    }
                }
            }
        }
        Set<Integer> noise = noiseLines(lines);
        keep.removeAll(noise);

        StringBuilder excerpt = new StringBuilder();
        int previous = 0;
        for (int line : keep) {
            if (previous != 0 && leftOutCode(previous, line, noise)) {
                excerpt.append(GAP).append('\n');
            }
            excerpt.append(line).append(": ").append(lines.get(line - 1)).append('\n');
            previous = line;
        }
        return excerpt.toString();
    }

    /** Whether code (not only blank lines or comments) was left out between two kept lines. */
    private static boolean leftOutCode(int previous, int next, Set<Integer> noise) {
        for (int line = previous + 1; line < next; line++) {
            if (!noise.contains(line)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The line with the method body's opening brace: the first {@code {} at or after the line with the method
     * name (so braces in annotations before it are skipped). Without one (an abstract method), the last line.
     */
    private static int bodyStartLine(MethodAnalysis method, List<String> lines) {
        int signature = method.startLine();
        for (int line = method.startLine(); line <= method.endLine(); line++) {
            if (lines.get(line - 1).contains(method.name() + "(")) {
                signature = line;
                break;
            }
        }
        for (int line = signature; line <= method.endLine(); line++) {
            if (lines.get(line - 1).contains("{")) {
                return line;
            }
        }
        return method.endLine();
    }

    /** Lines (1-based) that carry no code: blank lines, comments, package and import statements. */
    static Set<Integer> noiseLines(List<String> lines) {
        Set<Integer> noise = new TreeSet<>();
        boolean inBlockComment = false;
        for (int i = 0; i < lines.size(); i++) {
            String text = lines.get(i).strip();
            if (inBlockComment) {
                noise.add(i + 1);
                inBlockComment = !text.contains("*/");
            } else if (text.isEmpty() || text.startsWith("//") || text.startsWith("import ")
                    || text.startsWith("package ")) {
                noise.add(i + 1);
            } else if (text.startsWith("/*")) {
                noise.add(i + 1);
                inBlockComment = !text.contains("*/");
            }
        }
        return noise;
    }
}
