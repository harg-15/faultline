package com.shop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
class ShopController {
    private static final Logger log = LoggerFactory.getLogger(ShopController.class);
    private final CatalogService catalog;
    private final OrderService orders;
    private final ReportService reports;

    ShopController(CatalogService catalog, OrderService orders, ReportService reports) {
        this.catalog = catalog;
        this.orders = orders;
        this.reports = reports;
    }

    record OrderRequest(String customer, String coupon, int[] items) {}

    @GetMapping("/products/search")
    Object search(@RequestParam String q) { return catalog.search(q); }

    @GetMapping("/categories/{id}/path")
    Object path(@PathVariable int id) { return Map.of("path", catalog.path(id)); }

    @PostMapping("/orders")
    Object order(@RequestBody OrderRequest request) { return Map.of("order", orders.place(request)); }

    @GetMapping("/reports/daily")
    Object report(@RequestParam int day) { return Map.of("orders", reports.daily(day)); }

    @ExceptionHandler(EmptyResultDataAccessException.class)
    ResponseEntity<?> missing(jakarta.servlet.http.HttpServletRequest request) {
        log.warn("{} {} not found", request.getMethod(), request.getRequestURI());
        return ResponseEntity.notFound().build();
    }

    @ExceptionHandler(Throwable.class)
    ResponseEntity<?> failed(Throwable e, jakarta.servlet.http.HttpServletRequest request) {
        log.error("{} {} failed with 500", request.getMethod(), request.getRequestURI(), e);
        return ResponseEntity.internalServerError().body(Map.of("error", "internal error"));
    }
}
