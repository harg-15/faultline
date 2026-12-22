package com.shop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
class ReportService {
    private static final Logger log = LoggerFactory.getLogger(ReportService.class);
    private final DataSource db;
    private final String fault;
    private final Map<String, byte[]> rendered = new ConcurrentHashMap<>();

    ReportService(DataSource db, @Value("${shop.fault}") String fault) {
        this.db = db;
        this.fault = fault;
    }

    long daily(int day) throws RuntimeException {
        try {
            Connection connection = db.getConnection();
            boolean close = !fault.equals("leak");
            try {
                ResultSet rows = connection.createStatement().executeQuery("SELECT count(*) FROM orders");
                rows.next();
                long count = rows.getLong(1);
                if (fault.equals("memory")) {
                    rendered.put(day + "-" + System.nanoTime(), new byte[8_000_000]);
                    log.info("Report for day {} rendered, {} reports cached", day, rendered.size());
                } else {
                    log.info("Report for day {} rendered", day);
                }
                return count;
            } finally {
                if (close) connection.close();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Report for day " + day + " failed", e);
        }
    }
}
