package com.example.catalog.product;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** Business logic for products. */
public class ProductService {

    private static final BigDecimal MAX_DISCOUNT_PERCENT = new BigDecimal("50");

    private final ProductRepository productRepository;

    public ProductService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public Product findProduct(String sku) {
        return productRepository.findBySku(sku)
                .orElseThrow(() -> new IllegalArgumentException("Unknown product: " + sku));
    }

    public List<Product> listProducts() {
        return productRepository.findAll();
    }

    public Product applyDiscount(String sku, BigDecimal percent) {
        if (percent.signum() < 0 || percent.compareTo(MAX_DISCOUNT_PERCENT) > 0) {
            throw new IllegalArgumentException("Discount must be between 0 and 50 percent.");
        }
        Product product = findProduct(sku);
        BigDecimal factor = BigDecimal.ONE.subtract(percent.movePointLeft(2));
        Product discounted = new Product(product.sku(), product.name(),
                product.price().multiply(factor).setScale(2, RoundingMode.HALF_UP));
        productRepository.save(discounted);
        return discounted;
    }
}
