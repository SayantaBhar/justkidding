package com.justkidding;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class JustKiddingApplication {
    public static void main(String[] args) {
        SpringApplication.run(JustKiddingApplication.class, args);
    }
}
