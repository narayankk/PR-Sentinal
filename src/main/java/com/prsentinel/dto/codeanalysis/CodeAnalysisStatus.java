package com.prsentinel.dto.codeanalysis;

/** Outcome of the Java code impact analysis. Independent of the Phase 1 ingestion status. */
public enum CodeAnalysisStatus {

    /** Every changed Java file and every repository file was analysed. */
    COMPLETED,

    /** The analysis ran, but some files were missing or could not be parsed; see {@code warnings}. */
    PARTIAL,

    /** Nothing to analyse: no Java file was changed, or no changed Java file was available. */
    SKIPPED,

    /** The analysis failed unexpectedly (e.g. the source provider failed); the ingestion itself still succeeded. */
    FAILED
}
