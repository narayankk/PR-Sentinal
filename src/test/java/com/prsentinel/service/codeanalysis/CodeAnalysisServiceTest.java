package com.prsentinel.service.codeanalysis;

import com.prsentinel.client.source.CodeSourceProvider;
import com.prsentinel.dto.codeanalysis.CodeAnalysisStatus;
import com.prsentinel.dto.codeanalysis.CodeImpactReport;
import com.prsentinel.dto.codeanalysis.CodeImpactReport.ChangedJavaFile;
import com.prsentinel.dto.pullrequest.FileChange;
import com.prsentinel.dto.pullrequest.FileChangeType;
import com.prsentinel.dto.pullrequest.MergeRequest;
import com.prsentinel.dto.source.SourceFile;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CodeAnalysisServiceTest {

    private final List<String> providerCalls = new ArrayList<>();

    @Test
    void skipsMergeRequestsWithoutJavaFilesWithoutLoadingSources() {
        CodeAnalysisService service = serviceWith(List.of(new SourceFile("src/main/java/a/A.java", "class A {}")));

        CodeImpactReport report = service.analyze(mergeRequest(
                change("README.md", FileChangeType.MODIFIED),
                change("src/main/resources/application.yml", FileChangeType.MODIFIED)));

        assertThat(report.status()).isEqualTo(CodeAnalysisStatus.SKIPPED);
        assertThat(report.summary()).isEqualTo("No Java files were changed; Java code analysis was skipped.");
        assertThat(report.changedJavaFiles()).isEmpty();
        assertThat(report.warnings()).isEmpty();
        assertThat(providerCalls).isEmpty();
    }

    @Test
    void loadsSourcesOfTheSourceBranchAndAnalysesOnlyJavaFiles() {
        CodeAnalysisService service = serviceWith(List.of(
                new SourceFile("src/main/java/a/A.java", "package a; class A { B b; }"),
                new SourceFile("src/main/java/a/B.java", "package a; class B {}")));

        CodeImpactReport report = service.analyze(mergeRequest(
                change("src/main/java/a/B.java", FileChangeType.MODIFIED),
                change("README.md", FileChangeType.MODIFIED)));

        assertThat(providerCalls).containsExactly("7@feature/x");
        assertThat(report.status()).isEqualTo(CodeAnalysisStatus.COMPLETED);
        assertThat(report.changedJavaFiles()).containsExactly(
                new ChangedJavaFile("src/main/java/a/B.java", FileChangeType.MODIFIED, true));
        assertThat(report.potentiallyAffectedClasses()).extracting(CodeImpactReport.RelatedClass::qualifiedName)
                .containsExactly("a.A");
    }

    @Test
    void skipsWithWarningWhenNoSourcesAreAvailable() {
        CodeImpactReport report = serviceWith(List.of())
                .analyze(mergeRequest(change("src/main/java/a/B.java", FileChangeType.MODIFIED)));

        assertThat(report.status()).isEqualTo(CodeAnalysisStatus.SKIPPED);
        assertThat(report.warnings()).containsExactly(
                "No Java sources are available for project 7 at 'feature/x'; Java code analysis was skipped.");
        assertThat(report.changedJavaFiles()).extracting(ChangedJavaFile::analysed).containsExactly(false);
    }

    @Test
    void providerFailureIsReportedWithoutFailingTheIngestion() {
        CodeSourceProvider failing = (projectId, ref) -> {
            throw new IllegalStateException("repository unavailable");
        };
        CodeAnalysisService service = new CodeAnalysisService(failing, new JavaSourceParser(), new CodeImpactAnalyzer());

        CodeImpactReport report = service.analyze(mergeRequest(change("src/main/java/a/B.java", FileChangeType.MODIFIED)));

        assertThat(report.status()).isEqualTo(CodeAnalysisStatus.FAILED);
        assertThat(report.warnings()).containsExactly("Java code analysis failed: repository unavailable");
    }

    // ------------------------------------------------------------------ helpers

    private CodeAnalysisService serviceWith(List<SourceFile> sources) {
        CodeSourceProvider provider = (projectId, ref) -> {
            providerCalls.add(projectId + "@" + ref);
            return sources;
        };
        return new CodeAnalysisService(provider, new JavaSourceParser(), new CodeImpactAnalyzer());
    }

    private static FileChange change(String path, FileChangeType type) {
        return new FileChange(path, path, type, "@@ -1 +1 @@\n-a\n+b\n");
    }

    private static MergeRequest mergeRequest(FileChange... changes) {
        return new MergeRequest(1, 2, 7, "Title", null, "feature/x", "main", "demo-user-a", List.of(changes));
    }
}
