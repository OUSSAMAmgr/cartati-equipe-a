package com.cartati.acquirer.config;

import java.time.Clock;
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Horloge UTC injectée, à la microseconde : c'est la précision de PostgreSQL ({@code timestamptz}). Une date
 * gardée en mémoire avec ses nanosecondes différerait de la même date relue en base, et la réponse rejouée
 * d'un doublon ne serait plus identique à la première.
 */
@Configuration
public class ClockConfig {

    @Bean
    public Clock clock() {
        return Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000));
    }
}
