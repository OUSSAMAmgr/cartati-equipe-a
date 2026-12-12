package com.cartati.acquirer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Banque acquéreur (équipe A) : la banque du commerçant. Elle génère le parcours de paiement, l'inscrit
 * EN_ATTENTE avant d'appeler le switch, et n'affiche AUTORISEE que sur une réponse explicite.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
// Récupération des paiements EN_ATTENTE (PendingPaymentRecoveryJob)
@EnableScheduling
public class AcquirerServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AcquirerServiceApplication.class, args);
    }
}
