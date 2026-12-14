package com.prsentinel.service.codeanalysis;

import com.prsentinel.dto.codeanalysis.ClassAnalysis;
import com.prsentinel.dto.codeanalysis.ClassDependency;
import com.prsentinel.dto.codeanalysis.ClassDependency.Relation;
import com.prsentinel.dto.codeanalysis.JavaFileAnalysis;
import com.prsentinel.dto.codeanalysis.MethodAnalysis;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Class-level dependency graph of a repository: one node per top-level class, one edge "A uses B" when class A
 * refers to class B.
 *
 * <p>Name matching, no compiler-level resolution: a type name used in class A (see
 * {@link ClassAnalysis#referencedTypes()}) is linked to a repository class when it is
 * <ol>
 *   <li>a fully qualified name of a repository class, or</li>
 *   <li>explicitly imported ({@code import com.example.Foo;}), or</li>
 *   <li>a class in the same package, or</li>
 *   <li>available through a wildcard import ({@code import com.example.*;}).</li>
 * </ol>
 * An explicit import of a non-repository class wins over a same-named repository class in another package.
 * Names that match no repository class (JDK and library types) create no edge. Static imports of a repository
 * class's members also create an edge.
 */
public final class DependencyGraph {

    /**
     * @param analysis parsed class, {@code null} for classes that no longer have a source (deleted files)
     */
    public record Node(String qualifiedName, String simpleName, String path, boolean test, ClassAnalysis analysis) {
    }

    private final Map<String, Node> nodes;                     // qualified name -> node
    private final Map<String, List<ClassDependency>> outgoing; // from -> edges
    private final Map<String, List<ClassDependency>> incoming; // to -> edges

    private DependencyGraph(Map<String, Node> nodes, List<ClassDependency> edges) {
        this.nodes = nodes;
        this.outgoing = new TreeMap<>();
        this.incoming = new TreeMap<>();
        for (ClassDependency edge : edges) {
            outgoing.computeIfAbsent(edge.from(), key -> new ArrayList<>()).add(edge);
            incoming.computeIfAbsent(edge.to(), key -> new ArrayList<>()).add(edge);
        }
    }

    /**
     * @param files           parsed repository files; files with {@code parsed = false} are ignored
     * @param additionalNodes classes without source (e.g. deleted by the merge request), so that remaining
     *                        references to them become edges
     */
    public static DependencyGraph build(List<JavaFileAnalysis> files, Collection<Node> additionalNodes) {
        Map<String, Node> nodes = new TreeMap<>();
        for (JavaFileAnalysis file : files) {
            if (!file.parsed()) {
                continue;
            }
            for (ClassAnalysis type : file.classes()) {
                nodes.put(type.qualifiedName(),
                        new Node(type.qualifiedName(), type.name(), file.path(), file.isTestSource(), type));
            }
        }
        additionalNodes.forEach(node -> nodes.putIfAbsent(node.qualifiedName(), node));

        List<ClassDependency> edges = new ArrayList<>();
        for (JavaFileAnalysis file : files) {
            if (!file.parsed()) {
                continue;
            }
            for (ClassAnalysis type : file.classes()) {
                edges.addAll(edgesOf(type, file, nodes));
            }
        }
        return new DependencyGraph(nodes, edges);
    }

    public Collection<Node> nodes() {
        return nodes.values();
    }

    public Optional<Node> node(String qualifiedName) {
        return Optional.ofNullable(nodes.get(qualifiedName));
    }

    /** Classes used by the given class. */
    public List<ClassDependency> dependenciesOf(String qualifiedName) {
        return outgoing.getOrDefault(qualifiedName, List.of());
    }

    /** Classes that use the given class. */
    public List<ClassDependency> dependentsOf(String qualifiedName) {
        return incoming.getOrDefault(qualifiedName, List.of());
    }

    // ------------------------------------------------------------------ building

    private static List<ClassDependency> edgesOf(ClassAnalysis type, JavaFileAnalysis file, Map<String, Node> nodes) {
        Map<String, Set<Relation>> relationsByTarget = new TreeMap<>();
        Map<String, Set<String>> callsByTarget = new TreeMap<>();

        for (String reference : type.referencedTypes()) {
            String target = resolve(reference, file, nodes);
            if (target == null || target.equals(type.qualifiedName())) {
                continue;
            }
            String simpleName = nodes.get(target).simpleName();
            Set<String> calls = calledMethods(type, simpleName);
            Set<Relation> relations = relationsByTarget.computeIfAbsent(target, key -> EnumSet.noneOf(Relation.class));
            relations.addAll(relationsTo(type, simpleName, calls));
            callsByTarget.computeIfAbsent(target, key -> new TreeSet<>()).addAll(calls);
        }

        for (String imported : file.imports()) {
            if (!imported.startsWith("static ")) {
                continue;
            }
            // "static a.b.Util.method" or "static a.b.Util.*": the class is everything before the last segment
            String member = imported.substring("static ".length());
            String target = member.substring(0, member.lastIndexOf('.'));
            if (nodes.containsKey(target) && !target.equals(type.qualifiedName())) {
                relationsByTarget.computeIfAbsent(target, key -> EnumSet.noneOf(Relation.class))
                        .add(Relation.STATIC_IMPORT);
                callsByTarget.computeIfAbsent(target, key -> new TreeSet<>());
            }
        }

        return relationsByTarget.entrySet().stream()
                .map(entry -> new ClassDependency(type.qualifiedName(), entry.getKey(),
                        List.copyOf(entry.getValue()), List.copyOf(callsByTarget.get(entry.getKey()))))
                .toList();
    }

    /** Resolves a type name used in {@code file} to the qualified name of a repository class, or null. */
    static String resolve(String reference, JavaFileAnalysis file, Map<String, Node> nodes) {
        String name = reference;
        if (name.contains(".")) {
            if (nodes.containsKey(name)) {
                return name; // fully qualified
            }
            name = name.substring(0, name.indexOf('.')); // Outer.Inner -> Outer
        }
        for (String imported : file.imports()) {
            if (!imported.startsWith("static ") && !imported.endsWith(".*") && imported.endsWith("." + name)) {
                return nodes.containsKey(imported) ? imported : null; // explicit import wins
            }
        }
        String samePackage = file.packageName().isEmpty() ? name : file.packageName() + "." + name;
        if (nodes.containsKey(samePackage)) {
            return samePackage;
        }
        for (String imported : file.imports()) {
            if (!imported.startsWith("static ") && imported.endsWith(".*")) {
                String candidate = imported.substring(0, imported.length() - 1) + name;
                if (nodes.containsKey(candidate)) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private static Set<Relation> relationsTo(ClassAnalysis type, String target, Set<String> calls) {
        Set<Relation> relations = EnumSet.noneOf(Relation.class);
        if (type.extendsTypes().stream().anyMatch(name -> simpleName(name).equals(target))) {
            relations.add(Relation.EXTENDS);
        }
        if (type.implementsTypes().stream().anyMatch(name -> simpleName(name).equals(target))) {
            relations.add(Relation.IMPLEMENTS);
        }
        if (type.fields().stream().anyMatch(field -> simpleName(field.type()).equals(target))) {
            relations.add(Relation.FIELD);
        }
        if (!calls.isEmpty()) {
            relations.add(Relation.METHOD_CALL);
        }
        if (relations.isEmpty()) {
            relations.add(Relation.REFERENCE);
        }
        return relations;
    }

    private static Set<String> calledMethods(ClassAnalysis type, String target) {
        Set<String> calls = new TreeSet<>();
        for (MethodAnalysis method : type.methods()) {
            method.calls().stream()
                    .filter(call -> target.equals(call.targetType()))
                    .forEach(call -> calls.add(call.method()));
        }
        return calls;
    }

    /** "java.util.List&lt;Product&gt;[]" -> "List". */
    static String simpleName(String typeAsWritten) {
        String name = typeAsWritten;
        int generic = name.indexOf('<');
        if (generic >= 0) {
            name = name.substring(0, generic);
        }
        name = name.replace("[]", "").replace("...", "").trim();
        return name.substring(name.lastIndexOf('.') + 1);
    }
}
