package com.shop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
class CatalogService {
    private static final Logger log = LoggerFactory.getLogger(CatalogService.class);
    private final JdbcTemplate db;
    private final String fault;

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
        Map<String, Object> row = db.queryForMap("SELECT name, parent_id FROM categories WHERE id = ?", id);
        Integer parent = (Integer) row.get("parent_id");
        if (fault.equals("recursion")) {
            return path(parent == null ? id : parent) + " > " + row.get("name");
        }
        return parent == null ? (String) row.get("name") : path(parent) + " > " + row.get("name");
    }
}
