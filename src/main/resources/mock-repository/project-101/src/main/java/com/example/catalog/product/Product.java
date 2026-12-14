package com.example.catalog.product;

import java.math.BigDecimal;

/** A product in the synthetic catalog. */
public record Product(String sku, String name, BigDecimal price) {
}
