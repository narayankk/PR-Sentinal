package com.example.catalog.product;

import java.util.List;
import java.util.Optional;

/** Storage for products. */
public interface ProductRepository {

    Optional<Product> findBySku(String sku);

    List<Product> findAll();

    void save(Product product);
}
