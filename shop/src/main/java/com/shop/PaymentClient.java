package com.shop;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

@Component
class PaymentClient {
    private static final Logger log = LoggerFactory.getLogger(PaymentClient.class);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final String url, key, fault;
    private final Duration timeout;

    PaymentClient(@Value("${payment.url}") String url, @Value("${payment.key}") String key,
                  @Value("${payment.timeout}") Duration timeout, @Value("${shop.fault}") String fault) {
        this.url = url;
        this.key = key;
        this.timeout = timeout;
        this.fault = fault;
    }

    String charge(String order, long amount) {
        HttpResponse<String> response;
        try {
            response = http.send(HttpRequest.newBuilder(URI.create(url + "/charge?order=" + order + "&amount=" + amount))
                    .timeout(timeout).header("X-Api-Key", key).build(), HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            log.error("Payment provider call failed for order {} at {}: {}", order, url, e.toString());
            throw new IllegalStateException("Payment failed for order " + order, e);
        }
        if (response.statusCode() != 200) {
            log.error("Payment provider answered {} for order {}: {}", response.statusCode(), order, response.body());
            throw new IllegalStateException("Payment provider returned HTTP " + response.statusCode());
        }
        JsonNode body = json.readTree(response.body());
        JsonNode id = body.get(fault.equals("client-format") ? "payment_id" : "paymentId");
        if (id == null) {
            log.error("Cannot read payment response for order {}: expected field '{}' in {}", order,
                    fault.equals("client-format") ? "payment_id" : "paymentId", response.body());
            throw new IllegalStateException("Unreadable payment response");
        }
        return id.asString();
    }
}
