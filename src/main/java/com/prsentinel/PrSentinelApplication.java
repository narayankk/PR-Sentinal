package com.prsentinel;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point of PR Sentinel.
 *
 * <p>{@code @SpringBootApplication} turns on auto-configuration and component scanning
 * for {@code com.prsentinel} and all of its sub-packages.
 */
@SpringBootApplication
public class PrSentinelApplication {

    public static void main(String[] args) {
        SpringApplication.run(PrSentinelApplication.class, args);
    }
}
