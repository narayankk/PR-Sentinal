package com.prsentinel.service.codeanalysis;

import com.prsentinel.dto.codeanalysis.ClassAnalysis;
import com.prsentinel.dto.codeanalysis.ClassAnalysis.Field;
import com.prsentinel.dto.codeanalysis.ClassAnalysis.Kind;
import com.prsentinel.dto.codeanalysis.JavaFileAnalysis;
import com.prsentinel.dto.codeanalysis.MethodAnalysis;
import com.prsentinel.dto.codeanalysis.MethodAnalysis.MethodCall;
import com.prsentinel.dto.source.SourceFile;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JavaSourceParserTest {

    private static final String PATH = "src/main/java/com/example/shop/OrderService.java";

    private static final String ORDER_SERVICE = """
            package com.example.shop;

            import com.example.shop.payment.PaymentGateway;
            import java.math.BigDecimal;
            import java.util.*;
            import static java.util.Objects.requireNonNull;

            /** Synthetic sample. */
            public class OrderService extends BaseService implements Auditable, Comparable<OrderService> {

                private static final int MAX_ITEMS = 10;
                private final OrderRepository orderRepository;
                private final PaymentGateway paymentGateway;

                public OrderService(OrderRepository orderRepository, PaymentGateway paymentGateway) {
                    this.orderRepository = requireNonNull(orderRepository);
                    this.paymentGateway = paymentGateway;
                }

                public Order placeOrder(String customerId, List<OrderLine> lines) {
                    Order order = new Order(customerId, lines);
                    orderRepository.save(order);
                    this.paymentGateway.charge(customerId, order.total());
                    audit("placed");
                    return order;
                }

                public BigDecimal total(Order order) {
                    var copy = order;
                    return BigDecimal.valueOf(copy.count()).max(BigDecimal.ZERO);
                }

                @Override
                public int compareTo(OrderService other) {
                    return 0;
                }
            }
            """;

    private final JavaSourceParser parser = new JavaSourceParser();

    @Test
    void parsesPackageImportsAndClassDeclaration() {
        JavaFileAnalysis file = parser.parse(new SourceFile(PATH, ORDER_SERVICE));

        assertThat(file.parsed()).isTrue();
        assertThat(file.problems()).isEmpty();
        assertThat(file.packageName()).isEqualTo("com.example.shop");
        assertThat(file.imports()).containsExactly(
                "com.example.shop.payment.PaymentGateway",
                "java.math.BigDecimal",
                "java.util.*",
                "static java.util.Objects.requireNonNull");

        assertThat(file.classes()).hasSize(1);
        ClassAnalysis type = file.classes().get(0);
        assertThat(type.name()).isEqualTo("OrderService");
        assertThat(type.qualifiedName()).isEqualTo("com.example.shop.OrderService");
        assertThat(type.kind()).isEqualTo(Kind.CLASS);
        assertThat(type.extendsTypes()).containsExactly("BaseService");
        assertThat(type.implementsTypes()).containsExactly("Auditable", "Comparable");
        assertThat(type.startLine()).isEqualTo(9);
        assertThat(type.endLine()).isEqualTo(37);
    }

    @Test
    void extractsFieldsMethodsParametersAndReturnTypes() {
        ClassAnalysis type = parser.parse(new SourceFile(PATH, ORDER_SERVICE)).classes().get(0);

        assertThat(type.fields()).containsExactly(
                new Field("MAX_ITEMS", "int"),
                new Field("orderRepository", "OrderRepository"),
                new Field("paymentGateway", "PaymentGateway"));

        assertThat(type.methods()).extracting(MethodAnalysis::name)
                .containsExactly("OrderService", "placeOrder", "total", "compareTo");

        MethodAnalysis constructor = type.methods().get(0);
        assertThat(constructor.constructor()).isTrue();
        assertThat(constructor.returnType()).isNull();
        assertThat(constructor.parameters())
                .containsExactly("OrderRepository orderRepository", "PaymentGateway paymentGateway");

        MethodAnalysis placeOrder = type.methods().get(1);
        assertThat(placeOrder.constructor()).isFalse();
        assertThat(placeOrder.returnType()).isEqualTo("Order");
        assertThat(placeOrder.parameters()).containsExactly("String customerId", "List<OrderLine> lines");
        assertThat(placeOrder.startLine()).isEqualTo(20);
        assertThat(placeOrder.endLine()).isEqualTo(26);
    }

    @Test
    void resolvesMethodCallTargetsFromDeclaredTypes() {
        ClassAnalysis type = parser.parse(new SourceFile(PATH, ORDER_SERVICE)).classes().get(0);

        assertThat(type.methods().get(0).calls()).containsExactly(
                new MethodCall("OrderService", "requireNonNull")); // unqualified (static import): own class
        assertThat(type.methods().get(1).calls()).containsExactly(
                new MethodCall("OrderRepository", "save"),         // field
                new MethodCall("PaymentGateway", "charge"),        // this.field
                new MethodCall("Order", "total"),                  // local variable
                new MethodCall("OrderService", "audit"));          // own method
        assertThat(type.methods().get(2).calls()).containsExactly(
                new MethodCall(null, "max"),                       // chained call: not resolved
                new MethodCall("BigDecimal", "valueOf"),           // static call
                new MethodCall(null, "count"));                    // 'var' variable: type unknown
    }

    @Test
    void collectsReferencedTypesButNotTheClassItselfOrConstants() {
        ClassAnalysis type = parser.parse(new SourceFile(PATH, ORDER_SERVICE)).classes().get(0);

        assertThat(type.referencedTypes()).containsExactly(
                "Auditable", "BaseService", "BigDecimal", "Comparable", "List", "Order", "OrderLine",
                "OrderRepository", "Override", "PaymentGateway", "String");
    }

    @Test
    void parsesInterfacesRecordsEnumsAndModernSyntax() {
        String source = """
                package com.example.shop;

                public sealed interface Shape permits Circle, Square {
                    double area();
                }

                record Circle(double radius, Unit unit) implements Shape {
                    public double area() {
                        return switch (unit) {
                            case CM -> Math.PI * radius * radius;
                            case MM -> Math.PI * radius * radius / 100;
                        };
                    }
                }

                record Square(double side) implements Shape {
                    public double area() { return side * side; }
                }

                enum Unit { CM, MM }
                """;

        JavaFileAnalysis file = parser.parse(new SourceFile("src/main/java/com/example/shop/Shape.java", source));

        assertThat(file.parsed()).isTrue();
        assertThat(file.classes()).extracting(ClassAnalysis::name, ClassAnalysis::kind).containsExactly(
                org.assertj.core.groups.Tuple.tuple("Shape", Kind.INTERFACE),
                org.assertj.core.groups.Tuple.tuple("Circle", Kind.RECORD),
                org.assertj.core.groups.Tuple.tuple("Square", Kind.RECORD),
                org.assertj.core.groups.Tuple.tuple("Unit", Kind.ENUM));
        ClassAnalysis circle = file.classes().get(1);
        assertThat(circle.fields()).containsExactly(new Field("radius", "double"), new Field("unit", "Unit"));
        assertThat(circle.implementsTypes()).containsExactly("Shape");
        assertThat(file.classes().get(0).methods()).extracting(MethodAnalysis::name).containsExactly("area");
    }

    @Test
    void reportsInvalidJavaInsteadOfThrowing() {
        String broken = """
                package com.example.shop;

                public class Broken {
                    public void run( {
                    }
                """;

        JavaFileAnalysis file = parser.parse(new SourceFile("src/main/java/com/example/shop/Broken.java", broken));

        assertThat(file.parsed()).isFalse();
        assertThat(file.classes()).isEmpty();
        assertThat(file.problems()).isNotEmpty().allSatisfy(problem -> assertThat(problem).startsWith("line "));
    }

    @Test
    void handlesEmptyAndNullContent() {
        JavaFileAnalysis empty = parser.parse(new SourceFile("src/main/java/Empty.java", ""));
        JavaFileAnalysis nullContent = parser.parse(new SourceFile("src/main/java/Null.java", null));

        assertThat(empty.parsed()).isTrue();
        assertThat(empty.classes()).isEmpty();
        assertThat(nullContent.parsed()).isTrue();
        assertThat(nullContent.packageName()).isEmpty();
    }

    @Test
    void recognisesTestSourcesByPath() {
        assertThat(parser.parse(new SourceFile("src/test/java/a/FooTest.java", "class FooTest {}")).isTestSource()).isTrue();
        assertThat(parser.parse(new SourceFile("module/src/test/java/a/FooTest.java", "class FooTest {}")).isTestSource()).isTrue();
        assertThat(parser.parse(new SourceFile("src/main/java/a/Foo.java", "class Foo {}")).isTestSource()).isFalse();
    }
}
