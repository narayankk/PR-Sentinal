package com.example.catalog.product;

import java.math.BigDecimal;

/** Reporting on the catalog. Uses the repository directly, not ProductService. */
public class ProductReportService {

    private final ProductRepository productRepository;

    public ProductReportService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public BigDecimal totalCatalogValue() {
        return productRepository.findAll().stream()
                .map(Product::price)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
