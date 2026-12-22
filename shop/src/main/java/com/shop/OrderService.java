package com.shop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

@Service
class OrderService {
    private static final Logger log = LoggerFactory.getLogger(OrderService.class);
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final PaymentClient payments;
    private final Path invoices;
    private final String fault;

    OrderService(JdbcTemplate db, TransactionTemplate tx, PaymentClient payments,
                 @Value("${invoice.dir}") Path invoices, @Value("${shop.fault}") String fault) throws IOException {
        this.db = db;
        this.tx = tx;
        this.payments = payments;
        this.invoices = Files.createDirectories(invoices);
        this.fault = fault;
    }

    String place(ShopController.OrderRequest request) {
        int[] items = request.items().clone();
        if (!fault.equals("deadlock")) Arrays.sort(items); // everyone locks stock rows in the same order
        String number = fault.equals("duplicate-number")
                ? "ORD-" + System.currentTimeMillis()
                : "ORD-" + db.queryForObject("SELECT nextval('order_numbers')", Long.class);
        long total = tx.execute(status -> {
            long sum = 0;
            for (int item : items) {
                db.update("UPDATE products SET sold = sold + 1 WHERE id = ?", item);
                sum += db.queryForObject("SELECT price FROM products WHERE id = ?", Long.class, item);
                pause(25);
            }
            sum -= discount(request, sum, items.length);
            if (fault.equals("schema")) {
                db.update("INSERT INTO orders(number, customer, total, gift_note) VALUES (?, ?, ?, ?)", number, request.customer(), sum, "");
            } else {
                db.update("INSERT INTO orders(number, customer, total) VALUES (?, ?, ?)", number, request.customer(), sum);
            }
            return sum;
        });
        String payment = payments.charge(number, total);
        writeInvoice(number, total);
        log.info("Order {} placed by {}, total {}, payment {}", number, request.customer(), total, payment);
        return number;
    }

    private long discount(ShopController.OrderRequest request, long sum, int count) {
        if (fault.equals("null-coupon")) return request.coupon().startsWith("SAVE") ? sum / 10 : 0;
        if (fault.equals("divide")) return sum / (count - 1) / 20; // average of the other items
        return request.coupon() != null && request.coupon().startsWith("SAVE") ? sum / 10 : 0;
    }

    private void writeInvoice(String number, long total) {
        byte[] content = fault.equals("disk") ? new byte[60_000] : ("Invoice " + number + " total " + total).getBytes();
        try {
            Path file = invoices.resolve(number + ".txt");
            Files.write(file, content);
            if (!fault.equals("disk")) Files.delete(file); // handed to the mail queue
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write invoice " + number, e);
        }
    }

    private static void pause(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
