package com.prsentinel.service.codeanalysis;

import com.prsentinel.dto.codeanalysis.ClassDependency;
import com.prsentinel.dto.codeanalysis.ClassDependency.Relation;
import com.prsentinel.dto.codeanalysis.JavaFileAnalysis;
import com.prsentinel.dto.source.SourceFile;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DependencyGraphTest {

    private final JavaSourceParser parser = new JavaSourceParser();

    @Test
    void linksClassesInTheSamePackageWithFieldAndCallRelations() {
        DependencyGraph graph = graphOf(
                file("src/main/java/a/Service.java", """
                        package a;
                        public class Service {
                            private final Repository repository;
                            Service(Repository repository) { this.repository = repository; }
                            void run() { repository.load(); repository.store(); }
                        }
                        """),
                file("src/main/java/a/Repository.java", """
                        package a;
                        public class Repository { void load() {} void store() {} }
                        """));

        assertThat(graph.dependenciesOf("a.Service")).containsExactly(
                new ClassDependency("a.Service", "a.Repository",
                        List.of(Relation.FIELD, Relation.METHOD_CALL), List.of("load", "store")));
        assertThat(graph.dependentsOf("a.Repository")).extracting(ClassDependency::from).containsExactly("a.Service");
        assertThat(graph.dependenciesOf("a.Repository")).isEmpty();
    }

    @Test
    void linksClassesAcrossPackagesThroughExplicitAndWildcardImports() {
        DependencyGraph graph = graphOf(
                file("src/main/java/web/Controller.java", """
                        package web;
                        import core.Service;
                        import model.*;
                        public class Controller {
                            Item show(Service service) { return service.find(); }
                        }
                        """),
                file("src/main/java/core/Service.java", "package core; public class Service { model.Item find() { return null; } }"),
                file("src/main/java/model/Item.java", "package model; public record Item(String id) {}"));

        assertThat(graph.dependenciesOf("web.Controller")).containsExactly(
                new ClassDependency("web.Controller", "core.Service", List.of(Relation.METHOD_CALL), List.of("find")),
                new ClassDependency("web.Controller", "model.Item", List.of(Relation.REFERENCE), List.of()));
        // a fully qualified name in the code also creates an edge
        assertThat(graph.dependenciesOf("core.Service")).extracting(ClassDependency::to).containsExactly("model.Item");
    }

    @Test
    void doesNotLinkSameSimpleNameFromAnotherPackageOrJdkTypes() {
        DependencyGraph graph = graphOf(
                file("src/main/java/a/User.java", """
                        package a;
                        import java.util.List;
                        public class User {
                            List<String> names;
                            Item item;            // there is no a.Item; b.Item is not imported
                        }
                        """),
                file("src/main/java/b/Item.java", "package b; public class Item {}"),
                file("src/main/java/c/Other.java", """
                        package c;
                        import org.library.Item;  // explicit import of a library class wins over c.Item
                        public class Other { Item item; }
                        """),
                file("src/main/java/c/Item.java", "package c; public class Item {}"));

        assertThat(graph.dependenciesOf("a.User")).isEmpty();
        assertThat(graph.dependenciesOf("c.Other")).isEmpty();
    }

    @Test
    void recordsInheritanceAndStaticImports() {
        DependencyGraph graph = graphOf(
                file("src/main/java/a/Impl.java", """
                        package a;
                        import static a.Util.helper;
                        public class Impl extends Base implements Api {
                            public void call() { helper(); }
                        }
                        """),
                file("src/main/java/a/Base.java", "package a; public abstract class Base {}"),
                file("src/main/java/a/Api.java", "package a; public interface Api { void call(); }"),
                file("src/main/java/a/Util.java", "package a; public final class Util { static void helper() {} }"));

        assertThat(graph.dependenciesOf("a.Impl")).containsExactly(
                new ClassDependency("a.Impl", "a.Api", List.of(Relation.IMPLEMENTS), List.of()),
                new ClassDependency("a.Impl", "a.Base", List.of(Relation.EXTENDS), List.of()),
                new ClassDependency("a.Impl", "a.Util", List.of(Relation.STATIC_IMPORT), List.of()));
    }

    @Test
    void ignoresUnparsableFilesAndAddsNodesWithoutSource() {
        JavaFileAnalysis broken = parser.parse(new SourceFile("src/main/java/a/Broken.java", "class {"));
        JavaFileAnalysis user = parser.parse(new SourceFile("src/main/java/a/User.java",
                "package a; class User { Removed removed; Broken broken; }"));

        DependencyGraph graph = DependencyGraph.build(List.of(broken, user),
                List.of(new DependencyGraph.Node("a.Removed", "Removed", "src/main/java/a/Removed.java", false, null)));

        assertThat(graph.dependenciesOf("a.User")).extracting(ClassDependency::to).containsExactly("a.Removed");
        assertThat(graph.node("a.Removed")).isPresent();
    }

    // ------------------------------------------------------------------ helpers

    private static SourceFile file(String path, String content) {
        return new SourceFile(path, content);
    }

    private DependencyGraph graphOf(SourceFile... files) {
        List<JavaFileAnalysis> parsed = Arrays.stream(files).map(parser::parse).toList();
        assertThat(parsed).allMatch(JavaFileAnalysis::parsed);
        return DependencyGraph.build(parsed, List.of());
    }
}
