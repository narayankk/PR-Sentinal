package com.prsentinel.dto.codeanalysis;

import com.prsentinel.dto.pullrequest.FileChangeType;

import java.util.List;

/**
 * Java code impact analysis of one merge request. Part of the webhook response ({@code codeAnalysis}).
 *
 * <p>The categories are kept separate on purpose:
 * <ul>
 *   <li>{@code changedClasses}: classes declared in Java files changed by the merge request;</li>
 *   <li>{@code dependenciesUsed}: classes the changed classes use. A change does not affect them;</li>
 *   <li>{@code potentiallyAffectedClasses}: non-test classes that directly use a changed class;</li>
 *   <li>{@code potentiallyAffectedTests}: test classes that directly use a changed class or are named after it.</li>
 * </ul>
 *
 * @param status                     outcome of the analysis
 * @param summary                    one-line human-readable summary
 * @param repositoryFilesAnalyzed    number of Java files of the repository that were parsed for the dependency graph
 * @param changedJavaFiles           Java files changed by the merge request and whether they could be analysed
 * @param parsedChangedFiles         parse result (classes, methods, imports, ...) of each changed Java file
 * @param changedClasses             directly changed classes
 * @param dependenciesUsed           classes used by the changed classes
 * @param potentiallyAffectedClasses classes that depend on a changed class
 * @param potentiallyAffectedTests   tests that depend on a changed class or follow the {@code <Class>Test} naming
 * @param dependencies               all dependencies from or to a changed class
 * @param warnings                   problems that make the analysis incomplete (missing sources, parse errors)
 * @param limitations                general limitations of the analysis method
 */
public record CodeImpactReport(
        CodeAnalysisStatus status,
        String summary,
        int repositoryFilesAnalyzed,
        List<ChangedJavaFile> changedJavaFiles,
        List<JavaFileAnalysis> parsedChangedFiles,
        List<ChangedClass> changedClasses,
        List<RelatedClass> dependenciesUsed,
        List<RelatedClass> potentiallyAffectedClasses,
        List<RelatedClass> potentiallyAffectedTests,
        List<ClassDependency> dependencies,
        List<String> warnings,
        List<String> limitations) {

    public static final List<String> LIMITATIONS = List.of(
            "Dependencies are matched by class name using the package, explicit imports and wildcard imports; "
                    + "there is no compiler-level symbol resolution (inherited members, overloads, generics, "
                    + "reflection and dependency injection by configuration are not resolved).",
            "Only direct dependents of the changed classes are reported, not indirect (transitive) ones.",
            "Changed methods are derived from diff line numbers and the source of the merge request's source branch.");

    /** A report without analysis, e.g. because no Java file was changed. */
    public static CodeImpactReport withoutAnalysis(CodeAnalysisStatus status, String summary,
                                                   List<ChangedJavaFile> changedJavaFiles, List<String> warnings) {
        return new CodeImpactReport(status, summary, 0, List.copyOf(changedJavaFiles), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.copyOf(warnings), LIMITATIONS);
    }

    /**
     * @param path       repository path
     * @param changeType how the file was changed
     * @param analysed   false when the source was not available or could not be parsed (see warnings)
     */
    public record ChangedJavaFile(String path, FileChangeType changeType, boolean analysed) {
    }

    /**
     * @param qualifiedName          qualified class name
     * @param path                   repository path
     * @param changeType             how its file was changed
     * @param test                   true for test classes
     * @param changedMethods         methods and constructors whose lines were changed (all of them for added files;
     *                               none for deleted files)
     * @param changesOutsideMethods  true when lines outside methods changed (fields, imports, annotations, ...)
     */
    public record ChangedClass(
            String qualifiedName,
            String path,
            FileChangeType changeType,
            boolean test,
            List<String> changedMethods,
            boolean changesOutsideMethods) {
    }

    /**
     * A class related to one or more changed classes.
     *
     * @param qualifiedName       qualified class name
     * @param path                repository path
     * @param relatedTo           qualified names of the changed classes it is related to
     * @param reasons             why it is listed, e.g. "ProductController calls ProductService.applyDiscount()"
     * @param callsChangedMethods changed methods (as {@code Class.method}) that this class calls; only for
     *                            potentially affected classes and tests
     */
    public record RelatedClass(
            String qualifiedName,
            String path,
            List<String> relatedTo,
            List<String> reasons,
            List<String> callsChangedMethods) {
    }
}
