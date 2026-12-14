package com.prsentinel.dto.codeanalysis;

import java.util.List;

/**
 * Result of parsing one Java source file.
 *
 * @param path        path relative to the repository root
 * @param packageName package name, empty for the default package
 * @param imports     imports as written, e.g. {@code java.util.List}, {@code com.example.*},
 *                    {@code static org.junit.jupiter.api.Assertions.assertEquals}
 * @param classes     top-level types declared in the file (nested types are part of their enclosing type)
 * @param parsed      false when the file could not be parsed; {@code classes} is then empty
 * @param problems    parser messages (with line numbers) when {@code parsed} is false
 */
public record JavaFileAnalysis(
        String path,
        String packageName,
        List<String> imports,
        List<ClassAnalysis> classes,
        boolean parsed,
        List<String> problems) {

    public static JavaFileAnalysis unparsable(String path, List<String> problems) {
        return new JavaFileAnalysis(path, "", List.of(), List.of(), false, List.copyOf(problems));
    }

    /** True for files under {@code src/test/}, the Maven/Gradle test source convention. */
    public boolean isTestSource() {
        return path.startsWith("src/test/") || path.contains("/src/test/");
    }
}
