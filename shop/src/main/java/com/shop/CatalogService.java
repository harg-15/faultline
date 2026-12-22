package com.shop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
class CatalogService {
    private static final Logger log = LoggerFactory.getLogger(CatalogService.class);
    private final JdbcTemplate db;
    private final String fault;
    private final Map<Integer, Category> categories = new ConcurrentHashMap<>(); // they almost never change

    private record Category(String name, Integer parent) {}

    CatalogService(JdbcTemplate db, @Value("${shop.fault}") String fault) {
        this.db = db;
        this.fault = fault;
    }

    List<Map<String, Object>> search(String q) {
        long start = System.nanoTime();
        String sql = fault.equals("slow-query")
                ? "SELECT id, name FROM products WHERE lower(description) LIKE '%' || lower(?) || '%' ORDER BY name LIMIT 20"
                : "SELECT id, name FROM products WHERE name LIKE ? || '%' ORDER BY name LIMIT 20";
        List<Map<String, Object>> found = db.queryForList(sql, q);
        long ms = (System.nanoTime() - start) / 1_000_000;
        if (ms > 500) log.warn("Slow query took {} ms: {}", ms, sql);
        return found;
    }

    /** "Shoes > Running > Trail": walks up from a category to its top parent. */
    String path(int id) {
        Category category = categories.computeIfAbsent(id, this::load);
        String name = category.name();
        Integer parent = category.parent();
        if (fault.equals("recursion")) {
            return path(parent == null ? id : parent) + " > " + name;
        }
        return parent == null ? name : path(parent) + " > " + name;
    }

    private Category load(int id) {
        return db.queryForObject("SELECT name, parent_id FROM categories WHERE id = ?",
                (row, n) -> new Category(row.getString("name"), (Integer) row.getObject("parent_id")), id);
    }
}
