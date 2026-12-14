package com.prsentinel.service.codeanalysis;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Problem;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.AnnotationDeclaration;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.CallableDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.ConstructorDeclaration;
import com.github.javaparser.ast.body.EnumDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.RecordDeclaration;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.nodeTypes.NodeWithImplements;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.Type;
import com.github.javaparser.ast.type.TypeParameter;
import com.prsentinel.dto.codeanalysis.ClassAnalysis;
import com.prsentinel.dto.codeanalysis.ClassAnalysis.Field;
import com.prsentinel.dto.codeanalysis.ClassAnalysis.Kind;
import com.prsentinel.dto.codeanalysis.JavaFileAnalysis;
import com.prsentinel.dto.codeanalysis.MethodAnalysis;
import com.prsentinel.dto.codeanalysis.MethodAnalysis.MethodCall;
import com.prsentinel.dto.source.SourceFile;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Parses one Java source file with JavaParser (syntax only, Java 21 language level) and extracts package,
 * imports, top-level types, fields, methods, method calls and referenced type names.
 *
 * <p>No symbol resolution is done: types are recorded by name as written in the source. The target type of a
 * method call is determined only from declared types of fields, parameters and local variables
 * ({@code productRepository.findBySku()} → {@code ProductRepository}), from type names for static calls
 * ({@code BigDecimal.valueOf()}) and as the own class for unqualified calls.
 *
 * <p>A file with syntax errors is returned with {@code parsed = false} and the parser messages; partial results
 * are not used.
 */
@Component
public class JavaSourceParser {

    private static final int MAX_PROBLEMS = 3;
    private static final int MAX_PROBLEM_LENGTH = 200;

    public JavaFileAnalysis parse(SourceFile file) {
        ParseResult<CompilationUnit> result;
        try {
            // A new parser per file: JavaParser instances are not thread-safe.
            JavaParser parser = new JavaParser(
                    new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.JAVA_21));
            result = parser.parse(file.content() == null ? "" : file.content());
        } catch (RuntimeException e) {
            return JavaFileAnalysis.unparsable(file.path(), List.of("Parser error: " + e.getMessage()));
        }
        if (!result.isSuccessful() || result.getResult().isEmpty()) {
            List<String> problems = result.getProblems().stream()
                    .limit(MAX_PROBLEMS)
                    .map(JavaSourceParser::describe)
                    .toList();
            return JavaFileAnalysis.unparsable(file.path(), problems.isEmpty() ? List.of("Unknown parse error") : problems);
        }

        CompilationUnit unit = result.getResult().get();
        String packageName = unit.getPackageDeclaration().map(p -> p.getNameAsString()).orElse("");
        List<String> imports = unit.getImports().stream().map(JavaSourceParser::describe).toList();
        List<ClassAnalysis> classes = unit.getTypes().stream().map(type -> analyseType(type, packageName)).toList();
        return new JavaFileAnalysis(file.path(), packageName, imports, classes, true, List.of());
    }

    // ------------------------------------------------------------------ types

    private static ClassAnalysis analyseType(TypeDeclaration<?> type, String packageName) {
        String name = type.getNameAsString();

        List<String> extendsTypes = type instanceof ClassOrInterfaceDeclaration declaration
                ? names(declaration.getExtendedTypes()) : List.of();
        List<String> implementsTypes = type instanceof NodeWithImplements<?> implementing
                ? names(implementing.getImplementedTypes()) : List.of();

        List<Field> fields = new ArrayList<>();
        Map<String, String> fieldTypes = new HashMap<>(); // field name -> simple type name
        if (type instanceof RecordDeclaration record) {
            for (Parameter component : record.getParameters()) {
                fields.add(new Field(component.getNameAsString(), component.getTypeAsString()));
                putType(fieldTypes, component.getNameAsString(), component.getType());
            }
        }
        for (FieldDeclaration field : type.getFields()) {
            for (VariableDeclarator variable : field.getVariables()) {
                fields.add(new Field(variable.getNameAsString(), variable.getTypeAsString()));
                putType(fieldTypes, variable.getNameAsString(), variable.getType());
            }
        }

        List<MethodAnalysis> methods = new ArrayList<>();
        for (BodyDeclaration<?> member : type.getMembers()) {
            if (member instanceof MethodDeclaration method) {
                methods.add(analyseCallable(method, method.getNameAsString(), false, method.getTypeAsString(),
                        name, fieldTypes));
            } else if (member instanceof ConstructorDeclaration constructor) {
                methods.add(analyseCallable(constructor, name, true, null, name, fieldTypes));
            }
        }

        return new ClassAnalysis(name, packageName.isEmpty() ? name : packageName + "." + name, kindOf(type),
                extendsTypes, implementsTypes, List.copyOf(fields), List.copyOf(methods),
                referencedTypes(type), beginLine(type), endLine(type));
    }

    private static Kind kindOf(TypeDeclaration<?> type) {
        if (type instanceof ClassOrInterfaceDeclaration declaration) {
            return declaration.isInterface() ? Kind.INTERFACE : Kind.CLASS;
        }
        if (type instanceof EnumDeclaration) {
            return Kind.ENUM;
        }
        if (type instanceof RecordDeclaration) {
            return Kind.RECORD;
        }
        if (type instanceof AnnotationDeclaration) {
            return Kind.ANNOTATION;
        }
        return Kind.CLASS;
    }

    /**
     * Every type name used inside the type: type usages (fields, parameters, variables, {@code new}, generics,
     * casts, method references, ...), annotations and type names used as scope of static calls / constants.
     * Type parameters ({@code T}) and the type itself are excluded.
     */
    private static List<String> referencedTypes(TypeDeclaration<?> type) {
        Set<String> names = new TreeSet<>();
        type.findAll(ClassOrInterfaceType.class).forEach(t -> names.add(t.getNameWithScope()));
        type.findAll(AnnotationExpr.class).forEach(a -> names.add(a.getNameAsString()));

        Set<String> variableNames = new HashSet<>();
        type.findAll(VariableDeclarator.class).forEach(v -> variableNames.add(v.getNameAsString()));
        type.findAll(Parameter.class).forEach(p -> variableNames.add(p.getNameAsString()));
        type.findAll(MethodCallExpr.class).forEach(call -> call.getScope()
                .flatMap(scope -> staticScopeTypeName(scope, variableNames)).ifPresent(names::add));
        type.findAll(FieldAccessExpr.class).forEach(access ->
                staticScopeTypeName(access.getScope(), variableNames).ifPresent(names::add));

        type.findAll(TypeParameter.class).forEach(p -> names.remove(p.getNameAsString()));
        names.remove(type.getNameAsString());
        return List.copyOf(names);
    }

    /** {@code BigDecimal} in {@code BigDecimal.valueOf(1)} or {@code RoundingMode.HALF_UP}. */
    private static Optional<String> staticScopeTypeName(Expression scope, Set<String> variableNames) {
        if (scope.isNameExpr()) {
            String name = scope.asNameExpr().getNameAsString();
            if (!variableNames.contains(name) && looksLikeTypeName(name)) {
                return Optional.of(name);
            }
        }
        return Optional.empty();
    }

    // ------------------------------------------------------------------ methods

    private static MethodAnalysis analyseCallable(CallableDeclaration<?> callable, String name, boolean constructor,
                                                  String returnType, String ownClass, Map<String, String> fieldTypes) {
        List<String> parameters = callable.getParameters().stream()
                .map(p -> p.getTypeAsString() + (p.isVarArgs() ? "..." : "") + " " + p.getNameAsString())
                .toList();

        // Declared types of everything a call can be made on: fields, then parameters and local variables.
        Map<String, String> variableTypes = new HashMap<>(fieldTypes);
        callable.getParameters().forEach(p -> putType(variableTypes, p.getNameAsString(), p.getType()));
        callable.findAll(VariableDeclarator.class)
                .forEach(v -> putType(variableTypes, v.getNameAsString(), v.getType()));

        Set<MethodCall> calls = new LinkedHashSet<>();
        for (MethodCallExpr call : callable.findAll(MethodCallExpr.class)) {
            calls.add(new MethodCall(targetType(call, variableTypes, fieldTypes, ownClass), call.getNameAsString()));
        }
        return new MethodAnalysis(name, constructor, returnType, parameters, List.copyOf(calls),
                beginLine(callable), endLine(callable));
    }

    private static String targetType(MethodCallExpr call, Map<String, String> variableTypes,
                                     Map<String, String> fieldTypes, String ownClass) {
        if (call.getScope().isEmpty()) {
            return ownClass; // unqualified call: own (or inherited / statically imported) method
        }
        Expression scope = call.getScope().get();
        if (scope.isThisExpr()) {
            return ownClass;
        }
        if (scope.isNameExpr()) {
            String name = scope.asNameExpr().getNameAsString();
            if (variableTypes.containsKey(name)) {
                return variableTypes.get(name);
            }
            return looksLikeTypeName(name) ? name : null; // static call such as BigDecimal.valueOf()
        }
        if (scope.isFieldAccessExpr() && scope.asFieldAccessExpr().getScope().isThisExpr()) {
            return fieldTypes.get(scope.asFieldAccessExpr().getNameAsString()); // this.productRepository.save()
        }
        return null; // chained calls, array elements, ... need real type resolution
    }

    // ------------------------------------------------------------------ helpers

    /** Records the simple type name of a variable; {@code var} declarations are skipped (type unknown). */
    private static void putType(Map<String, String> types, String variableName, Type type) {
        Type elementType = type.getElementType();
        if (elementType.isVarType()) {
            return;
        }
        types.put(variableName, elementType.isClassOrInterfaceType()
                ? elementType.asClassOrInterfaceType().getNameAsString()
                : elementType.asString());
    }

    /** "ProductService" or "BigDecimal", but not "sku" or the constant "MAX_VALUE". */
    private static boolean looksLikeTypeName(String name) {
        return Character.isUpperCase(name.charAt(0)) && !name.equals(name.toUpperCase());
    }

    private static List<String> names(NodeList<ClassOrInterfaceType> types) {
        return types.stream().map(ClassOrInterfaceType::getNameWithScope).toList();
    }

    private static String describe(ImportDeclaration declaration) {
        return (declaration.isStatic() ? "static " : "") + declaration.getNameAsString()
                + (declaration.isAsterisk() ? ".*" : "");
    }

    private static String describe(Problem problem) {
        String location = problem.getLocation()
                .flatMap(tokens -> tokens.getBegin().getRange())
                .map(range -> "line " + range.begin.line + ": ")
                .orElse("");
        String message = problem.getMessage().lines().findFirst().orElse("").trim();
        if (message.length() > MAX_PROBLEM_LENGTH) {
            message = message.substring(0, MAX_PROBLEM_LENGTH) + "...";
        }
        return location + message;
    }

    private static int beginLine(Node node) {
        return node.getBegin().map(position -> position.line).orElse(0);
    }

    private static int endLine(Node node) {
        return node.getEnd().map(position -> position.line).orElse(0);
    }
}
