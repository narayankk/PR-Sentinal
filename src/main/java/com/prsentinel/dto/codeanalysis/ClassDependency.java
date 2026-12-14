package com.prsentinel.dto.codeanalysis;

import java.util.List;

/**
 * A dependency between two classes of the repository: {@code from} uses {@code to}.
 *
 * @param from          qualified name of the class that uses the other class
 * @param to            qualified name of the used class
 * @param relations     how {@code to} is used (at least one)
 * @param calledMethods methods of {@code to} called by {@code from}, sorted
 */
public record ClassDependency(String from, String to, List<Relation> relations, List<String> calledMethods) {

    public enum Relation {
        EXTENDS,
        IMPLEMENTS,
        /** a field has this type */
        FIELD,
        /** methods of this type are called */
        METHOD_CALL,
        /** a member is imported statically */
        STATIC_IMPORT,
        /** any other use: parameter, return or local variable type, {@code new}, annotation, ... */
        REFERENCE
    }
}
