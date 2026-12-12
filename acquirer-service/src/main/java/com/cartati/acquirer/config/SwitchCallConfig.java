package com.cartati.acquirer.config;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Threads des appels au switch : un thread virtuel par appel (attente réseau sans bloquer de thread système). */
@Configuration
public class SwitchCallConfig {

    @Bean(destroyMethod = "shutdownNow")
    public ExecutorService switchCallExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
