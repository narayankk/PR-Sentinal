package com.prsentinel.service.review;

import com.prsentinel.client.source.CodeSourceProvider;
import com.prsentinel.dto.codeanalysis.ClassAnalysis;
import com.prsentinel.dto.codeanalysis.CodeImpactReport;
import com.prsentinel.dto.codeanalysis.JavaFileAnalysis;
import com.prsentinel.dto.codeanalysis.CodeImpactReport.ChangedClass;
import com.prsentinel.dto.codeanalysis.CodeImpactReport.RelatedClass;
import com.prsentinel.dto.pullrequest.FileChangeType;
import com.prsentinel.dto.review.PullRequestReviewRequest;
import com.prsentinel.dto.review.PullRequestReviewRequest.AcceptanceCriterion;
import com.prsentinel.dto.review.PullRequestReviewRequest.ChangedFile;
import com.prsentinel.dto.source.SourceFile;
import com.prsentinel.service.codeanalysis.JavaSourceParser;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Builds the material the model reviews, from the Phase 1 and Phase 2 results:
 * merge request text, Jira ticket, the code impact analysis, diffs, and line-numbered source files in priority
 * order (changed classes, related tests, potentially affected classes, used classes) up to a size limit.
 * The acceptance criteria to check come last, after the material.
 *
 * <p>Source files are shown as {@link SourceExcerpt excerpts} by default ({@code pr-sentinel.review.source-excerpts}):
 * only the relevant method bodies, with their real line numbers, so that more of the relevant code fits.
 *
 * <p>The source files shown are also returned whole, so that quoted evidence can be verified against the real
 * source lines (and line numbers) of the files the model was given.
 */
@Component
public class ReviewContextBuilder {

    /**
     * @param prompt       user prompt for the model
     * @param sourceLines  source files included in the prompt (path → lines)
     * @param diffs        diffs included in the prompt (path → diff)
     * @param limitations  what had to be left out
     */
    public record ReviewContext(String prompt, Map<String, List<String>> sourceLines, Map<String, String> diffs,
                                List<String> limitations) {
    }

    static final String EXCERPT_LIMITATION = "Source files are shown as excerpts: declarations, the changed methods, "
            + "the methods that call them and the methods they call. Other method bodies, comments and imports are "
            + "left out.";

    private final CodeSourceProvider codeSourceProvider;
    private final JavaSourceParser parser;
    private final int maxSourceChars;
    private final int maxDiffChars;
    private final boolean sourceExcerpts;

    @Autowired
    public ReviewContextBuilder(CodeSourceProvider codeSourceProvider,
                                JavaSourceParser parser,
                                @Value("${pr-sentinel.review.max-source-chars:40000}") int maxSourceChars,
                                @Value("${pr-sentinel.review.max-diff-chars:30000}") int maxDiffChars,
                                @Value("${pr-sentinel.review.source-excerpts:true}") boolean sourceExcerpts) {
        this.codeSourceProvider = codeSourceProvider;
        this.parser = parser;
        this.maxSourceChars = maxSourceChars;
        this.maxDiffChars = maxDiffChars;
        this.sourceExcerpts = sourceExcerpts;
    }

    /** Excerpts enabled (the default). */
    public ReviewContextBuilder(CodeSourceProvider codeSourceProvider, int maxSourceChars, int maxDiffChars) {
        this(codeSourceProvider, new JavaSourceParser(), maxSourceChars, maxDiffChars, true);
    }

    public ReviewContext build(PullRequestReviewRequest request) {
        List<String> limitations = new ArrayList<>();
        StringBuilder prompt = new StringBuilder();

        appendPullRequest(prompt, request);
        appendJira(prompt, request);
        appendCodeAnalysis(prompt, request.codeAnalysis());
        Map<String, String> diffs = appendDiffs(prompt, request.changedFiles(), limitations);
        Map<String, List<String>> sources = appendSources(prompt, request, limitations);
        appendCriteria(prompt, request); // last, so the question follows the material

        return new ReviewContext(prompt.toString(), sources, diffs, List.copyOf(limitations));
    }

    // ------------------------------------------------------------------ sections

    private static void appendPullRequest(StringBuilder prompt, PullRequestReviewRequest request) {
        var pr = request.pullRequest();
        prompt.append("# Merge request !").append(pr.iid()).append('\n')
                .append("Title: ").append(pr.title()).append('\n')
                .append("Description: ").append(orNone(pr.description())).append('\n')
                .append("Branch: ").append(pr.sourceBranch()).append(" -> ").append(pr.targetBranch()).append("\n\n");
    }

    private static void appendJira(StringBuilder prompt, PullRequestReviewRequest request) {
        var ticket = request.jiraTicket();
        if (ticket == null || !ticket.found()) {
            prompt.append("# Jira ticket\nNo Jira ticket is available for this merge request.\n\n");
            return;
        }
        prompt.append("# Jira ticket ").append(ticket.key()).append(" (").append(ticket.issueType()).append("): ")
                .append(ticket.summary()).append("\n## Description\n").append(orNone(ticket.description())).append("\n\n");
    }

    private static void appendCriteria(StringBuilder prompt, PullRequestReviewRequest request) {
        prompt.append("\n# Acceptance criteria to check\n");
        if (request.acceptanceCriteria().isEmpty()) {
            prompt.append("No acceptance criteria could be extracted.\n");
            return;
        }
        for (AcceptanceCriterion criterion : request.acceptanceCriteria()) {
            prompt.append(criterion.id()).append(": ").append(criterion.text()).append('\n');
        }
        prompt.append("\nCheck each acceptance criterion against the code above, following the steps in your instructions.\n");
    }

    private static void appendCodeAnalysis(StringBuilder prompt, CodeImpactReport analysis) {
        prompt.append("# Static code impact analysis (name-based, direct dependencies only)\n");
        if (analysis == null || analysis.changedClasses().isEmpty()) {
            prompt.append("Not available: ").append(analysis == null ? "no analysis" : analysis.summary()).append("\n\n");
            return;
        }
        for (ChangedClass changed : analysis.changedClasses()) {
            prompt.append("- Changed class ").append(changed.qualifiedName()).append(" (").append(changed.changeType())
                    .append(changed.test() ? ", test" : "").append("); changed methods: ")
                    .append(changed.changedMethods().isEmpty() ? "none" : String.join(", ", changed.changedMethods()))
                    .append(changed.changesOutsideMethods() ? "; also changes outside methods" : "").append('\n');
        }
        appendRelated(prompt, "Used by the changed classes", analysis.dependenciesUsed());
        appendRelated(prompt, "Potentially affected classes (use a changed class)", analysis.potentiallyAffectedClasses());
        appendRelated(prompt, "Related tests", analysis.potentiallyAffectedTests());
        if (analysis.potentiallyAffectedTests().isEmpty()) {
            prompt.append("- Related tests: none found\n");
        }
        analysis.warnings().forEach(warning -> prompt.append("- Analysis warning: ").append(warning).append('\n'));
        prompt.append('\n');
    }

    private static void appendRelated(StringBuilder prompt, String heading, List<RelatedClass> classes) {
        for (RelatedClass related : classes) {
            prompt.append("- ").append(heading).append(": ").append(related.qualifiedName()).append(" — ")
                    .append(String.join("; ", related.reasons()));
            if (!related.callsChangedMethods().isEmpty()) {
                prompt.append("; calls changed methods: ").append(String.join(", ", related.callsChangedMethods()));
            }
            prompt.append('\n');
        }
    }

    private Map<String, String> appendDiffs(StringBuilder prompt, List<ChangedFile> files, List<String> limitations) {
        Map<String, String> diffs = new LinkedHashMap<>();
        prompt.append("# Diff\n");
        int used = 0;
        for (ChangedFile file : files) {
            String diff = file.diff() == null ? "" : file.diff();
            if (used + diff.length() > maxDiffChars) {
                limitations.add("Diff of " + file.path() + " was not included (size limit).");
                continue;
            }
            used += diff.length();
            diffs.put(file.path(), diff);
            prompt.append("## ").append(file.path()).append(" (").append(file.changeType()).append(")\n```diff\n")
                    .append(diff.stripTrailing()).append("\n```\n");
        }
        prompt.append('\n');
        return diffs;
    }

    private Map<String, List<String>> appendSources(StringBuilder prompt, PullRequestReviewRequest request,
                                                    List<String> limitations) {
        Map<String, String> roles = sourceRoles(request.codeAnalysis());
        Map<String, List<String>> included = new LinkedHashMap<>();
        if (roles.isEmpty()) {
            return included;
        }

        Map<String, SourceFile> available;
        try {
            available = codeSourceProvider.findJavaSources(request.project().id(), request.pullRequest().sourceRef())
                    .stream().collect(Collectors.toMap(SourceFile::path, Function.identity(), (a, b) -> a));
        } catch (RuntimeException e) {
            limitations.add("Source files could not be loaded: " + e.getMessage());
            return included;
        }

        prompt.append("# Source files (source branch; each line starts with its line number)\n");
        if (sourceExcerpts) {
            prompt.append("Excerpts: a line \"").append(SourceExcerpt.GAP)
                    .append("\" marks left-out lines (other method bodies, comments, imports).\n");
        }
        SourceExcerpt.Relevance relevance = relevance(request.codeAnalysis());
        boolean excerptShown = false;
        int used = 0;
        for (Map.Entry<String, String> entry : roles.entrySet()) {
            SourceFile file = available.get(entry.getKey());
            if (file == null || file.content() == null) {
                limitations.add("Source of " + entry.getKey() + " (" + entry.getValue() + ") is not available.");
                continue;
            }
            List<String> lines = file.content().lines().toList();
            String text = excerptOrNull(file, lines, relevance);
            excerptShown |= text != null;
            if (text == null) {
                text = numbered(lines);
            }
            if (used + text.length() > maxSourceChars) {
                limitations.add("Source of " + entry.getKey() + " (" + entry.getValue() + ") was not included (size limit).");
                continue;
            }
            used += text.length();
            // the whole file is kept for evidence verification: quotes are checked against the real source lines
            included.put(file.path(), lines);
            prompt.append("## ").append(file.path()).append(" [").append(entry.getValue()).append("]\n```java\n")
                    .append(text).append("```\n");
        }
        if (excerptShown) {
            limitations.add(EXCERPT_LIMITATION);
        }
        return included;
    }

    /** The excerpt of a file, or {@code null} to show it whole (excerpts disabled, or the file cannot be parsed). */
    private String excerptOrNull(SourceFile file, List<String> lines, SourceExcerpt.Relevance relevance) {
        if (!sourceExcerpts) {
            return null;
        }
        JavaFileAnalysis analysis = parser.parse(file);
        return analysis.parsed() ? SourceExcerpt.render(analysis, lines, relevance) : null;
    }

    private static String numbered(List<String> lines) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            text.append(i + 1).append(": ").append(lines.get(i)).append('\n');
        }
        return text.toString();
    }

    /**
     * A method is relevant if it is a changed method, calls a changed method, or is called by a changed method.
     * Classes are matched by simple name, as in the impact analysis.
     */
    private static SourceExcerpt.Relevance relevance(CodeImpactReport analysis) {
        Map<String, Set<String>> changedMethods = new HashMap<>();
        Set<String> calledByChanged = new HashSet<>();
        if (analysis != null) {
            for (ChangedClass changed : analysis.changedClasses()) {
                changedMethods.computeIfAbsent(simpleName(changed.qualifiedName()), key -> new HashSet<>())
                        .addAll(changed.changedMethods());
            }
            for (JavaFileAnalysis file : analysis.parsedChangedFiles()) {
                for (ClassAnalysis type : file.classes()) {
                    Set<String> changedHere = changedMethods.getOrDefault(type.name(), Set.of());
                    type.methods().stream()
                            .filter(method -> changedHere.contains(method.name()))
                            .flatMap(method -> method.calls().stream())
                            .filter(call -> call.targetType() != null)
                            .forEach(call -> calledByChanged.add(simpleName(call.targetType()) + "." + call.method()));
                }
            }
        }
        return (type, method) -> changedMethods.getOrDefault(type.name(), Set.of()).contains(method.name())
                || calledByChanged.contains(type.name() + "." + method.name())
                || method.calls().stream().anyMatch(call -> call.targetType() != null
                        && changedMethods.getOrDefault(simpleName(call.targetType()), Set.of()).contains(call.method()));
    }

    private static String simpleName(String typeName) {
        return typeName.substring(typeName.lastIndexOf('.') + 1);
    }

    /** Paths of the source files to show, in priority order, with their role. */
    private static Map<String, String> sourceRoles(CodeImpactReport analysis) {
        Map<String, String> roles = new LinkedHashMap<>();
        if (analysis == null) {
            return roles;
        }
        analysis.changedClasses().stream()
                .filter(changed -> changed.changeType() != FileChangeType.DELETED)
                .forEach(changed -> roles.putIfAbsent(changed.path(), "changed"));
        analysis.potentiallyAffectedTests().forEach(test -> putPath(roles, test, "related test"));
        analysis.potentiallyAffectedClasses().forEach(affected -> putPath(roles, affected, "uses the changed code"));
        analysis.dependenciesUsed().forEach(used -> putPath(roles, used, "used by the changed code"));
        return roles;
    }

    private static void putPath(Map<String, String> roles, RelatedClass related, String role) {
        if (related.path() != null) {
            roles.putIfAbsent(related.path(), role);
        }
    }

    private static String orNone(String text) {
        return text == null || text.isBlank() ? "(none)" : text.strip();
    }
}
