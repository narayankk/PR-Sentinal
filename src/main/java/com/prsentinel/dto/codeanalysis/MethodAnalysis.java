package com.prsentinel.dto.codeanalysis;

import java.util.List;

/**
 * A method or constructor.
 *
 * @param name        method name; for constructors the class name
 * @param constructor true for constructors
 * @param returnType  return type as written, {@code null} for constructors
 * @param parameters  parameters as written, e.g. {@code String sku}
 * @param calls       method calls in the body (including lambdas), without duplicates
 * @param startLine   first line of the declaration
 * @param endLine     last line of the declaration
 */
public record MethodAnalysis(
        String name,
        boolean constructor,
        String returnType,
        List<String> parameters,
        List<MethodCall> calls,
        int startLine,
        int endLine) {

    /**
     * A method call such as {@code productRepository.findBySku(sku)}.
     *
     * @param targetType simple name of the type the method is called on, when it can be determined without
     *                   compiler-level resolution: the declared type of a field, parameter or local variable,
     *                   a type name for static calls, or the own class for unqualified calls;
     *                   {@code null} otherwise (e.g. for chained calls)
     * @param method     called method name
     */
    public record MethodCall(String targetType, String method) {
    }
}
