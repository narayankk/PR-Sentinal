package com.example.catalog.category;

import java.util.ArrayList;
import java.util.List;

/** Product categories. */
public class CategoryService {

    private final List<String> categories = new ArrayList<>(List.of("Books", "Garden", "Toys"));

    public List<String> listCategories() {
        return List.copyOf(categories);
    }

    public void addCategory(String name) {
        if (categories.contains(name)) {
            throw new IllegalArgumentException("Category already exists: " + name);
        }
        categories.add(name);
    }
}
