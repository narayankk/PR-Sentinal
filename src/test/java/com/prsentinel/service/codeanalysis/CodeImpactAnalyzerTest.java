package com.prsentinel.service.codeanalysis;

import com.prsentinel.client.gitlab.MockGitLabClient;
import com.prsentinel.client.source.MockCodeSourceProvider;
import com.prsentinel.dto.codeanalysis.CodeAnalysisStatus;
import com.prsentinel.dto.codeanalysis.CodeImpactReport;
import com.prsentinel.dto.codeanalysis.CodeImpactReport.ChangedClass;
import com.prsentinel.dto.codeanalysis.CodeImpactReport.ChangedJavaFile;
import com.prsentinel.dto.codeanalysis.CodeImpactReport.RelatedClass;
import com.prsentinel.dto.codeanalysis.JavaFileAnalysis;
import com.prsentinel.dto.pullrequest.FileChange;
import com.prsentinel.dto.pullrequest.FileChangeType;
import com.prsentinel.dto.pullrequest.MergeRequest;
import com.prsentinel.dto.source.SourceFile;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CodeImpactAnalyzerTest {

    private final JavaSourceParser parser = new JavaSourceParser();
    private final CodeImpactAnalyzer analyzer = new CodeImpactAnalyzer();

    // ------------------------------------------------------------------ sample scenario (mock repository + MR !48)

    @Test
    void sampleScenarioSeparatesChangedUsedAffectedAndTestClasses() {
        MergeRequest mergeRequest = new MockGitLabClient().findMergeRequest(MockGitLabClient.PROJECT_ID, 48).orElseThrow();
        List<JavaFileAnalysis> repository = new MockCodeSourceProvider()
                .findJavaSources(MockGitLabClient.PROJECT_ID, mergeRequest.sourceBranch())
                .stream().map(parser::parse).toList();

        CodeImpactReport report = analyzer.analyze(mergeRequest.changes(), repository);

        assertThat(report.status()).isEqualTo(CodeAnalysisStatus.COMPLETED);
        assertThat(report.warnings()).isEmpty();
        assertThat(report.repositoryFilesAnalyzed()).isEqualTo(8);

        // directly changed
        assertThat(report.changedClasses()).containsExactly(new ChangedClass(
                "com.example.catalog.product.ProductService",
                "src/main/java/com/example/catalog/product/ProductService.java",
                FileChangeType.MODIFIED, false, List.of("applyDiscount"), true));

        // used by the changed class: listed, but not as affected
        assertThat(report.dependenciesUsed()).extracting(RelatedClass::qualifiedName).containsExactly(
                "com.example.catalog.product.Product",
                "com.example.catalog.product.ProductRepository");
        assertThat(report.dependenciesUsed().get(1).reasons()).containsExactly(
                "ProductService has a field of type ProductRepository and calls "
                        + "ProductRepository.findAll(), ProductRepository.findBySku(), ProductRepository.save()");

        // depends on the changed class
        assertThat(report.potentiallyAffectedClasses()).containsExactly(new RelatedClass(
                "com.example.catalog.web.ProductController",
                "src/main/java/com/example/catalog/web/ProductController.java",
                List.of("com.example.catalog.product.ProductService"),
                List.of("ProductController has a field of type ProductService and calls "
                        + "ProductService.applyDiscount(), ProductService.findProduct()"),
                List.of("ProductService.applyDiscount")));

        // test of the changed class (by reference and by name)
        assertThat(report.potentiallyAffectedTests()).hasSize(1);
        RelatedClass test = report.potentiallyAffectedTests().get(0);
        assertThat(test.qualifiedName()).isEqualTo("com.example.catalog.product.ProductServiceTest");
        assertThat(test.path()).isEqualTo("src/test/java/com/example/catalog/product/ProductServiceTest.java");
        assertThat(test.reasons()).containsExactly(
                "ProductServiceTest has a field of type ProductService and calls ProductService.applyDiscount()",
                "ProductServiceTest is named after ProductService");
        assertThat(test.callsChangedMethods()).containsExactly("ProductService.applyDiscount");

        // classes that only share a dependency, or are unrelated, are not reported
        List<String> reported = report.potentiallyAffectedClasses().stream().map(RelatedClass::qualifiedName).toList();
        assertThat(reported).doesNotContain(
                "com.example.catalog.product.ProductReportService",
                "com.example.catalog.product.InMemoryProductRepository",
                "com.example.catalog.category.CategoryService");

        assertThat(report.parsedChangedFiles()).singleElement()
                .satisfies(file -> assertThat(file.classes().get(0).methods()).hasSize(4));
        assertThat(report.summary()).isEqualTo("Changed classes: 1, dependencies used: 2, "
                + "potentially affected classes: 1, potentially affected tests: 1.");
    }

    // ------------------------------------------------------------------ other cases

    @Test
    void interfaceChangeAffectsImplementations() {
        List<JavaFileAnalysis> repository = parse(
                source("src/main/java/a/Api.java", "package a; public interface Api { void run(); }"),
                source("src/main/java/a/Impl.java", "package a; class Impl implements Api { public void run() {} }"));

        CodeImpactReport report = analyzer.analyze(List.of(modified("src/main/java/a/Api.java", null)), repository);

        assertThat(report.potentiallyAffectedClasses()).singleElement()
                .satisfies(related -> assertThat(related.reasons()).containsExactly("Impl implements Api"));
    }

    @Test
    void deletedClassReportsClassesThatStillReferToIt() {
        List<JavaFileAnalysis> repository = parse(
                source("src/main/java/a/User.java", "package a; class User { void run() { new LegacyParser().parse(); } }"));
        FileChange deleted = new FileChange("src/main/java/a/LegacyParser.java", "src/main/java/a/LegacyParser.java",
                FileChangeType.DELETED, "@@ -1 +0,0 @@\n-package a; class LegacyParser { void parse() {} }\n");

        CodeImpactReport report = analyzer.analyze(List.of(deleted), repository);

        assertThat(report.status()).isEqualTo(CodeAnalysisStatus.COMPLETED);
        assertThat(report.changedClasses()).containsExactly(new ChangedClass("a.LegacyParser",
                "src/main/java/a/LegacyParser.java", FileChangeType.DELETED, false, List.of(), false));
        assertThat(report.potentiallyAffectedClasses()).singleElement()
                .satisfies(related -> assertThat(related.qualifiedName()).isEqualTo("a.User"));
    }

    @Test
    void addedFileMarksAllMethodsAsChanged() {
        String content = "package a;\nclass Fresh {\n  void one() {}\n  void two() {}\n}\n";
        List<JavaFileAnalysis> repository = parse(source("src/main/java/a/Fresh.java", content));
        FileChange added = new FileChange("src/main/java/a/Fresh.java", "src/main/java/a/Fresh.java",
                FileChangeType.ADDED, "@@ -0,0 +1,5 @@\n+package a;\n+class Fresh {\n+  void one() {}\n+  void two() {}\n+}\n");

        CodeImpactReport report = analyzer.analyze(List.of(added), repository);

        assertThat(report.changedClasses().get(0).changedMethods()).containsExactly("one", "two");
    }

    @Test
    void changedTestIsNotListedAsAffectedAndTestsAreFoundByName() {
        List<JavaFileAnalysis> repository = parse(
                source("src/main/java/a/Calculator.java", "package a; public class Calculator { int add(int x) { return x; } }"),
                source("src/test/java/a/CalculatorTest.java", "package a; class CalculatorTest { }"),
                source("src/test/java/a/CalculatorIT.java", "package a; class CalculatorIT { Calculator calculator; }"));

        CodeImpactReport report = analyzer.analyze(List.of(
                modified("src/main/java/a/Calculator.java", null),
                modified("src/test/java/a/CalculatorTest.java", null)), repository);

        assertThat(report.changedClasses()).extracting(ChangedClass::qualifiedName, ChangedClass::test)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("a.Calculator", false),
                        org.assertj.core.groups.Tuple.tuple("a.CalculatorTest", true));
        assertThat(report.potentiallyAffectedTests()).extracting(RelatedClass::qualifiedName)
                .containsExactly("a.CalculatorIT"); // CalculatorTest was changed itself
        assertThat(report.potentiallyAffectedClasses()).isEmpty();
    }

    @Test
    void missingOrUnparsableChangedFilesMakeTheAnalysisPartial() {
        List<JavaFileAnalysis> repository = parse(
                source("src/main/java/a/Good.java", "package a; class Good {}"),
                source("src/main/java/a/Broken.java", "package a; class Broken {"),
                source("src/main/java/a/Unrelated.java", "package a; class Unrelated { void x( }"));

        CodeImpactReport report = analyzer.analyze(List.of(
                modified("src/main/java/a/Good.java", null),
                modified("src/main/java/a/Broken.java", null),
                modified("src/main/java/a/Missing.java", null)), repository);

        assertThat(report.status()).isEqualTo(CodeAnalysisStatus.PARTIAL);
        assertThat(report.changedJavaFiles()).extracting(ChangedJavaFile::path, ChangedJavaFile::analysed).containsExactly(
                org.assertj.core.groups.Tuple.tuple("src/main/java/a/Good.java", true),
                org.assertj.core.groups.Tuple.tuple("src/main/java/a/Broken.java", false),
                org.assertj.core.groups.Tuple.tuple("src/main/java/a/Missing.java", false));
        assertThat(report.warnings()).hasSize(3);
        assertThat(report.warnings().get(0)).startsWith(
                "Repository file src/main/java/a/Unrelated.java could not be parsed and is missing from the dependency graph: line ");
        assertThat(report.warnings().get(1)).startsWith("Changed file src/main/java/a/Broken.java could not be parsed");
        assertThat(report.warnings().get(2)).isEqualTo("Source of changed file src/main/java/a/Missing.java is not "
                + "available from the code source provider; the file was not analysed.");
    }

    @Test
    void skipsWhenNoChangedFileCanBeAnalysed() {
        CodeImpactReport report = analyzer.analyze(List.of(modified("src/main/java/a/Missing.java", null)),
                parse(source("src/main/java/a/Other.java", "package a; class Other {}")));

        assertThat(report.status()).isEqualTo(CodeAnalysisStatus.SKIPPED);
        assertThat(report.changedClasses()).isEmpty();
        assertThat(report.warnings()).hasSize(1);
    }

    @Test
    void derivesQualifiedNamesFromStandardSourcePaths() {
        assertThat(CodeImpactAnalyzer.qualifiedNameFromPath("src/main/java/com/example/Foo.java")).contains("com.example.Foo");
        assertThat(CodeImpactAnalyzer.qualifiedNameFromPath("service/src/test/java/a/FooTest.java")).contains("a.FooTest");
        assertThat(CodeImpactAnalyzer.qualifiedNameFromPath("scripts/Foo.java")).isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    private static SourceFile source(String path, String content) {
        return new SourceFile(path, content);
    }

    private List<JavaFileAnalysis> parse(SourceFile... files) {
        return Arrays.stream(files).map(parser::parse).toList();
    }

    private static FileChange modified(String path, String diff) {
        return new FileChange(path, path, FileChangeType.MODIFIED, diff);
    }
}
