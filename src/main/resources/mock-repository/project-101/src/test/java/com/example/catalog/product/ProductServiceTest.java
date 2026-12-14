package com.example.catalog.product;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProductServiceTest {

    private final InMemoryProductRepository repository = new InMemoryProductRepository();
    private final ProductService service = new ProductService(repository);

    @Test
    void appliesDiscountAndRoundsThePrice() {
        repository.save(new Product("SKU-1", "Garden chair", new BigDecimal("40.00")));

        Product discounted = service.applyDiscount("SKU-1", new BigDecimal("25"));

        assertEquals(new BigDecimal("30.00"), discounted.price());
    }

    @Test
    void rejectsDiscountAboveTheLimit() {
        assertThrows(IllegalArgumentException.class, () -> service.applyDiscount("SKU-1", new BigDecimal("60")));
    }
}
