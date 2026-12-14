package com.example.catalog.web;

import com.example.catalog.product.Product;
import com.example.catalog.product.ProductService;

import java.math.BigDecimal;

/** Entry point for product requests (framework annotations omitted to keep the sample self-contained). */
public class ProductController {

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    public Product getProduct(String sku) {
        return productService.findProduct(sku);
    }

    public Product applyDiscount(String sku, BigDecimal percent) {
        return productService.applyDiscount(sku, percent);
    }
}
