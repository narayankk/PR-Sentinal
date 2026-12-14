package com.prsentinel.service.codeanalysis;

import com.prsentinel.dto.codeanalysis.ClassAnalysis;
import com.prsentinel.dto.codeanalysis.ClassDependency;
import com.prsentinel.dto.codeanalysis.CodeAnalysisStatus;
import com.prsentinel.dto.codeanalysis.CodeImpactReport;
import com.prsentinel.dto.codeanalysis.CodeImpactReport.ChangedClass;
import com.prsentinel.dto.codeanalysis.CodeImpactReport.ChangedJavaFile;
import com.prsentinel.dto.codeanalysis.CodeImpactReport.RelatedClass;
import com.prsentinel.dto.codeanalysis.JavaFileAnalysis;
import com.prsentinel.dto.codeanalysis.MethodAnalysis;
import com.prsentinel.dto.pullrequest.FileChange;
import com.prsentinel.dto.pullrequest.FileChangeType;
import com.prsentinel.service.codeanalysis.DependencyGraph.Node;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Determines the impact of the changed Java files of a merge request, based on the parsed repository.
 *
 * <ol>
 *   <li>Changed classes: top-level classes of the changed files. Changed methods are those whose line range
 *       contains a changed line of the diff.</li>
 *   <li>Dependencies used: classes a changed (non-test) class uses. Listed for context; they are not affected.</li>
 *   <li>Potentially affected classes: non-test classes that directly use a changed class (one level only, to avoid
 *       reporting large parts of the repository).</li>
 *   <li>Potentially affected tests: test classes that directly use a changed class, or are named after it
 *       ({@code ProductServiceTest}, {@code ...Tests}, {@code ...IT}, {@code ...IntegrationTest}).</li>
 * </ol>
 * Classes changed by the merge request are never listed as affected or used.
 */
@Component
public class CodeImpactAnalyzer {

    private static final Pattern JAVA_SOURCE_PATH = Pattern.compile("(?:^|.*/)src/[^/]+/java/(.+)\\.java$");
    private static final List<String> TEST_SUFFIXES = List.of("Test", "Tests", "IT", "IntegrationTest");

    /**
     * @param javaChanges     changed Java files of the merge request
     * @param repositoryFiles parsed Java files of the repository at the merge request's source branch
     */
    public CodeImpactReport analyze(List<FileChange> javaChanges, List<JavaFileAnalysis> repositoryFiles) {
        List<String> warnings = new ArrayList<>();
        Map<String, JavaFileAnalysis> filesByPath = new LinkedHashMap<>();
        repositoryFiles.forEach(file -> filesByPath.put(file.path(), file));
        Set<String> changedPaths = javaChanges.stream().map(CodeImpactAnalyzer::pathOf).collect(Collectors.toSet());

        repositoryFiles.stream()
                .filter(file -> !file.parsed() && !changedPaths.contains(file.path()))
                .forEach(file -> warnings.add("Repository file " + file.path()
                        + " could not be parsed and is missing from the dependency graph: " + firstProblem(file)));

        // A deleted file is no longer in the source branch. Its class is added as a node without source,
        // so that classes still referring to it are found.
        Map<String, Node> deletedClasses = new LinkedHashMap<>();
        for (FileChange change : javaChanges) {
            String path = pathOf(change);
            if (change.changeType() == FileChangeType.DELETED && !filesByPath.containsKey(path)) {
                qualifiedNameFromPath(path).ifPresent(name -> deletedClasses.put(path,
                        new Node(name, simpleName(name), path, isTestPath(path), null)));
            }
        }

        DependencyGraph graph = DependencyGraph.build(repositoryFiles, deletedClasses.values());

        List<ChangedJavaFile> changedFiles = new ArrayList<>();
        List<JavaFileAnalysis> parsedChangedFiles = new ArrayList<>();
        List<ChangedClass> changedClasses = new ArrayList<>();
        for (FileChange change : javaChanges) {
            String path = pathOf(change);
            JavaFileAnalysis file = filesByPath.get(path);

            if (file == null && change.changeType() == FileChangeType.DELETED) {
                Node deleted = deletedClasses.get(path);
                if (deleted == null) {
                    warnings.add("Cannot determine the class of deleted file " + path
                            + " (not in a src/<set>/java/ folder); remaining references to it were not checked.");
                    changedFiles.add(new ChangedJavaFile(path, change.changeType(), false));
                } else {
                    changedClasses.add(new ChangedClass(deleted.qualifiedName(), path, change.changeType(),
                            deleted.test(), List.of(), false));
                    changedFiles.add(new ChangedJavaFile(path, change.changeType(), true));
                }
                continue;
            }
            if (file == null) {
                warnings.add("Source of changed file " + path
                        + " is not available from the code source provider; the file was not analysed.");
                changedFiles.add(new ChangedJavaFile(path, change.changeType(), false));
                continue;
            }
            parsedChangedFiles.add(file);
            if (!file.parsed()) {
                warnings.add("Changed file " + path + " could not be parsed; the file was not analysed: "
                        + firstProblem(file));
                changedFiles.add(new ChangedJavaFile(path, change.changeType(), false));
                continue;
            }
            changedFiles.add(new ChangedJavaFile(path, change.changeType(), true));
            Set<Integer> changedLines = ChangedLines.of(change.diff());
            for (ClassAnalysis type : file.classes()) {
                changedClasses.add(toChangedClass(type, path, change, file.isTestSource(), changedLines));
            }
        }

        int filesAnalyzed = (int) repositoryFiles.stream().filter(JavaFileAnalysis::parsed).count();
        if (changedClasses.isEmpty()) {
            return new CodeImpactReport(CodeAnalysisStatus.SKIPPED,
                    "None of the changed Java files could be analysed; see warnings.", filesAnalyzed,
                    List.copyOf(changedFiles), List.copyOf(parsedChangedFiles), List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.copyOf(warnings), CodeImpactReport.LIMITATIONS);
        }

        Impact impact = findImpact(changedClasses, graph);
        String summary = "Changed classes: " + changedClasses.size()
                + ", dependencies used: " + impact.used().size()
                + ", potentially affected classes: " + impact.affected().size()
                + ", potentially affected tests: " + impact.tests().size() + ".";
        return new CodeImpactReport(
                warnings.isEmpty() ? CodeAnalysisStatus.COMPLETED : CodeAnalysisStatus.PARTIAL,
                summary,
                filesAnalyzed,
                List.copyOf(changedFiles),
                List.copyOf(parsedChangedFiles),
                List.copyOf(changedClasses),
                impact.used(),
                impact.affected(),
                impact.tests(),
                impact.dependencies(),
                List.copyOf(warnings),
                CodeImpactReport.LIMITATIONS);
    }

    // ------------------------------------------------------------------ impact

    private record Impact(List<RelatedClass> used, List<RelatedClass> affected, List<RelatedClass> tests,
                          List<ClassDependency> dependencies) {
    }

    private static Impact findImpact(List<ChangedClass> changedClasses, DependencyGraph graph) {
        Set<String> changedNames = changedClasses.stream().map(ChangedClass::qualifiedName).collect(Collectors.toSet());
        Map<String, RelatedClassBuilder> used = new TreeMap<>();
        Map<String, RelatedClassBuilder> affected = new TreeMap<>();
        Map<String, RelatedClassBuilder> tests = new TreeMap<>();
        Set<ClassDependency> dependencies = new LinkedHashSet<>();

        for (ChangedClass changed : changedClasses) {
            String changedName = changed.qualifiedName();

            if (!changed.test()) {
                for (ClassDependency edge : graph.dependenciesOf(changedName)) {
                    dependencies.add(edge);
                    if (!changedNames.contains(edge.to())) {
                        builder(used, graph, edge.to()).add(changedName, describe(edge), List.of());
                    }
                }
            }

            for (ClassDependency edge : graph.dependentsOf(changedName)) {
                dependencies.add(edge);
                if (changedNames.contains(edge.from())) {
                    continue;
                }
                List<String> callsChangedMethods = edge.calledMethods().stream()
                        .filter(changed.changedMethods()::contains)
                        .map(method -> simpleName(changedName) + "." + method)
                        .toList();
                boolean test = graph.node(edge.from()).map(Node::test).orElse(false);
                builder(test ? tests : affected, graph, edge.from()).add(changedName, describe(edge), callsChangedMethods);
            }

            if (!changed.test()) {
                String simpleName = simpleName(changedName);
                for (Node node : graph.nodes()) {
                    if (node.test() && !changedNames.contains(node.qualifiedName())
                            && TEST_SUFFIXES.stream().anyMatch(suffix -> node.simpleName().equals(simpleName + suffix))) {
                        builder(tests, graph, node.qualifiedName()).add(changedName,
                                node.simpleName() + " is named after " + simpleName, List.of());
                    }
                }
            }
        }
        return new Impact(build(used), build(affected), build(tests), List.copyOf(dependencies));
    }

    /** "ProductController has a field of type ProductService and calls ProductService.applyDiscount()". */
    private static String describe(ClassDependency edge) {
        String target = simpleName(edge.to());
        List<String> parts = new ArrayList<>();
        for (ClassDependency.Relation relation : edge.relations()) {
            parts.add(switch (relation) {
                case EXTENDS -> "extends " + target;
                case IMPLEMENTS -> "implements " + target;
                case FIELD -> "has a field of type " + target;
                case METHOD_CALL -> "calls " + edge.calledMethods().stream()
                        .map(method -> target + "." + method + "()").collect(Collectors.joining(", "));
                case STATIC_IMPORT -> "statically imports members of " + target;
                case REFERENCE -> "references " + target;
            });
        }
        return simpleName(edge.from()) + " " + String.join(" and ", parts);
    }

    // ------------------------------------------------------------------ changed classes

    private static ChangedClass toChangedClass(ClassAnalysis type, String path, FileChange change, boolean test,
                                               Set<Integer> changedLines) {
        boolean wholeFile = change.changeType() == FileChangeType.ADDED && changedLines.isEmpty();
        List<String> changedMethods = type.methods().stream()
                .filter(method -> wholeFile || changedLines.stream().anyMatch(line -> contains(method, line)))
                .map(MethodAnalysis::name)
                .distinct()
                .toList();
        boolean changesOutsideMethods = changedLines.stream()
                .anyMatch(line -> type.methods().stream().noneMatch(method -> contains(method, line)));
        return new ChangedClass(type.qualifiedName(), path, change.changeType(), test, changedMethods,
                changesOutsideMethods);
    }

    private static boolean contains(MethodAnalysis method, int line) {
        return line >= method.startLine() && line <= method.endLine();
    }

    // ------------------------------------------------------------------ helpers

    /** A deleted file only has an old path; every other file is identified by its new path. */
    static String pathOf(FileChange change) {
        return change.changeType() == FileChangeType.DELETED ? change.oldPath() : change.newPath();
    }

    /** "src/main/java/com/example/Foo.java" -> "com.example.Foo". */
    static Optional<String> qualifiedNameFromPath(String path) {
        Matcher matcher = JAVA_SOURCE_PATH.matcher(path);
        return matcher.matches() ? Optional.of(matcher.group(1).replace('/', '.')) : Optional.empty();
    }

    private static boolean isTestPath(String path) {
        return path.startsWith("src/test/") || path.contains("/src/test/");
    }

    private static String simpleName(String qualifiedName) {
        return qualifiedName.substring(qualifiedName.lastIndexOf('.') + 1);
    }

    private static String firstProblem(JavaFileAnalysis file) {
        return file.problems().isEmpty() ? "unknown parse error" : file.problems().get(0);
    }

    private static RelatedClassBuilder builder(Map<String, RelatedClassBuilder> category, DependencyGraph graph,
                                               String qualifiedName) {
        String path = graph.node(qualifiedName).map(Node::path).orElse(null);
        return category.computeIfAbsent(qualifiedName, name -> new RelatedClassBuilder(name, path));
    }

    private static List<RelatedClass> build(Map<String, RelatedClassBuilder> category) {
        return category.values().stream().map(RelatedClassBuilder::build).toList();
    }

    private static final class RelatedClassBuilder {
        private final String qualifiedName;
        private final String path;
        private final Set<String> relatedTo = new LinkedHashSet<>();
        private final Set<String> reasons = new LinkedHashSet<>();
        private final Set<String> callsChangedMethods = new LinkedHashSet<>();

        RelatedClassBuilder(String qualifiedName, String path) {
            this.qualifiedName = qualifiedName;
            this.path = path;
        }

        void add(String changedClass, String reason, List<String> calledChangedMethods) {
            relatedTo.add(changedClass);
            reasons.add(reason);
            callsChangedMethods.addAll(calledChangedMethods);
        }

        RelatedClass build() {
            return new RelatedClass(qualifiedName, path, List.copyOf(relatedTo), List.copyOf(reasons),
                    List.copyOf(callsChangedMethods));
        }
    }
}
