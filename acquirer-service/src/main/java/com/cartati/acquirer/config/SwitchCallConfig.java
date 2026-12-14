package com.cartati.acquirer.config;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.cartati.commons.tracing.TracingExecutors;

/**
 * Threads des appels au switch : un thread virtuel par appel (attente réseau sans bloquer de thread système).
 * Le contexte de trace de la requête suit la tâche (L16) : l'appel au switch reste dans la trace du paiement.
 */
@Configuration
public class SwitchCallConfig {

    @Bean(destroyMethod = "shutdownNow")
    public ExecutorService switchCallExecutor() {
        return TracingExecutors.propagating(Executors.newVirtualThreadPerTaskExecutor());
    }
}
