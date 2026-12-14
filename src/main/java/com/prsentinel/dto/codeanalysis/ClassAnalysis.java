package com.prsentinel.dto.codeanalysis;

import java.util.List;

/**
 * A top-level type (class, interface, enum, record or annotation) found in a Java file.
 *
 * @param name            simple name, e.g. {@code ProductService}
 * @param qualifiedName   package + name, e.g. {@code com.example.catalog.product.ProductService}
 * @param kind            kind of type
 * @param extendsTypes    extended types as written, without type arguments
 * @param implementsTypes implemented interfaces as written, without type arguments
 * @param fields          fields (record components are listed as fields)
 * @param methods         methods and constructors declared directly in this type
 * @param referencedTypes names of all types used in this type (fields, parameters, local variables,
 *                        {@code new}, static calls, annotations, ...), including nested types; unresolved
 *                        names as written (simple or qualified)
 * @param startLine       first line of the declaration
 * @param endLine         last line of the declaration
 */
public record ClassAnalysis(
        String name,
        String qualifiedName,
        Kind kind,
        List<String> extendsTypes,
        List<String> implementsTypes,
        List<Field> fields,
        List<MethodAnalysis> methods,
        List<String> referencedTypes,
        int startLine,
        int endLine) {

    public enum Kind { CLASS, INTERFACE, ENUM, RECORD, ANNOTATION }

    /** @param type declared type as written, e.g. {@code List<Product>} */
    public record Field(String name, String type) {
    }
}
