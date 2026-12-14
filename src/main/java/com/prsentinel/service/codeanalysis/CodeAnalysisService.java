package com.prsentinel.service.codeanalysis;

import com.prsentinel.client.source.CodeSourceProvider;
import com.prsentinel.dto.codeanalysis.CodeAnalysisStatus;
import com.prsentinel.dto.codeanalysis.CodeImpactReport;
import com.prsentinel.dto.codeanalysis.CodeImpactReport.ChangedJavaFile;
import com.prsentinel.dto.codeanalysis.JavaFileAnalysis;
import com.prsentinel.dto.pullrequest.FileChange;
import com.prsentinel.dto.pullrequest.MergeRequest;
import com.prsentinel.dto.source.SourceFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Coordinates the Java code impact analysis of a merge request:
 * changed Java files → repository sources ({@link CodeSourceProvider}) → parsing ({@link JavaSourceParser})
 * → dependency graph and impact ({@link CodeImpactAnalyzer}).
 *
 * <p>The analysis never fails the ingestion: without Java changes it is {@code SKIPPED}, and unexpected errors
 * (e.g. from the source provider) produce a {@code FAILED} report with a warning.
 */
@Service
public class CodeAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(CodeAnalysisService.class);

    private final CodeSourceProvider codeSourceProvider;
    private final JavaSourceParser parser;
    private final CodeImpactAnalyzer impactAnalyzer;

    public CodeAnalysisService(CodeSourceProvider codeSourceProvider, JavaSourceParser parser,
                               CodeImpactAnalyzer impactAnalyzer) {
        this.codeSourceProvider = codeSourceProvider;
        this.parser = parser;
        this.impactAnalyzer = impactAnalyzer;
    }

    public CodeImpactReport analyze(MergeRequest mergeRequest) {
        List<FileChange> javaChanges = mergeRequest.changes().stream()
                .filter(change -> CodeImpactAnalyzer.pathOf(change).endsWith(".java"))
                .toList();
        if (javaChanges.isEmpty()) {
            return CodeImpactReport.withoutAnalysis(CodeAnalysisStatus.SKIPPED,
                    "No Java files were changed; Java code analysis was skipped.", List.of(), List.of());
        }
        List<ChangedJavaFile> notAnalysed = javaChanges.stream()
                .map(change -> new ChangedJavaFile(CodeImpactAnalyzer.pathOf(change), change.changeType(), false))
                .toList();

        try {
            List<SourceFile> sources = codeSourceProvider.findJavaSources(mergeRequest.projectId(), mergeRequest.sourceRef());
            if (sources.isEmpty()) {
                String message = "No Java sources are available for project " + mergeRequest.projectId()
                        + " at '" + mergeRequest.sourceRef() + "'; Java code analysis was skipped.";
                return CodeImpactReport.withoutAnalysis(CodeAnalysisStatus.SKIPPED, message, notAnalysed,
                        List.of(message));
            }
            List<JavaFileAnalysis> parsed = sources.stream().map(parser::parse).toList();
            CodeImpactReport report = impactAnalyzer.analyze(javaChanges, parsed);
            log.info("Code analysis of merge request !{}: {} - {}", mergeRequest.iid(), report.status(),
                    report.summary());
            return report;
        } catch (RuntimeException e) {
            log.warn("Code analysis of merge request !{} failed", mergeRequest.iid(), e);
            return CodeImpactReport.withoutAnalysis(CodeAnalysisStatus.FAILED, "Java code analysis failed.",
                    notAnalysed, List.of("Java code analysis failed: " + e.getMessage()));
        }
    }
}
