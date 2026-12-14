package com.prsentinel.service.review;

import com.prsentinel.dto.codeanalysis.JavaFileAnalysis;
import com.prsentinel.dto.source.SourceFile;
import com.prsentinel.service.codeanalysis.JavaSourceParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SourceExcerptTest {

    private static final String SOURCE = """
            package com.example.orders;

            import java.util.List;

            /**
             * Order handling.
             */
            public class OrderService {

                private final List<String> orders;

                OrderService(List<String> orders) {
                    this.orders = orders;
                }

                // the changed method
                public void place(String order) {
                    validate(order);
                    orders.add(order);
                }

                @SuppressWarnings({"unused"})
                private void validate(String order) {
                    if (order.isBlank()) {
                        throw new IllegalArgumentException("empty");
                    }
                }

                public int count() {
                    return orders.size();
                }
            }
            """;

    @Test
    void keepsRelevantMethodsWithRealLineNumbersAndLeavesOutOtherBodiesCommentsAndImports() {
        List<String> lines = SOURCE.lines().toList();
        JavaFileAnalysis analysis = new JavaSourceParser().parse(new SourceFile("OrderService.java", SOURCE));

        String excerpt = SourceExcerpt.render(analysis, lines,
                (type, method) -> method.name().equals("place") || method.name().equals("validate"));

        assertThat(excerpt).isEqualTo("""
                8: public class OrderService {
                10:     private final List<String> orders;
                12:     OrderService(List<String> orders) {
                ...
                14:     }
                17:     public void place(String order) {
                18:         validate(order);
                19:         orders.add(order);
                20:     }
                22:     @SuppressWarnings({"unused"})
                23:     private void validate(String order) {
                24:         if (order.isBlank()) {
                25:             throw new IllegalArgumentException("empty");
                26:         }
                27:     }
                29:     public int count() {
                ...
                31:     }
                32: }
                """);
    }
}
