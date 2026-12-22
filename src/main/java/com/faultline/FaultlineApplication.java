package com.faultline;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class FaultlineApplication {
    public static void main(String[] args) {
        SpringApplication.run(FaultlineApplication.class, args);
    }
}
