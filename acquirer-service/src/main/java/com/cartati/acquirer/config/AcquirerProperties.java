package com.cartati.acquirer.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paramètres de l'acquéreur (préfixe {@code cartati.acquirer}).
 *
 * @param acquirerId           identifiant de la banque acquéreur transmis au switch (BANK_A)
 * @param switchTimeout        budget A→B du contrat (10 s) : TimeLimiter ET timeout de lecture du RestClient
 * @param switchConnectTimeout délai d'ouverture de la connexion vers le switch
 * @param switchStatusTimeout  budget de la lecture du journal du switch (GET du statut, écran « en attente »)
 * @param switchUrl            {@code lb://switch-service} (Eureka) ou une URL directe (vrai service ou stub)
 */
@ConfigurationProperties("cartati.acquirer")
public record AcquirerProperties(
        @DefaultValue("BANK_A") String acquirerId,
        @DefaultValue("PT10S") Duration switchTimeout,
        @DefaultValue("PT1S") Duration switchConnectTimeout,
        @DefaultValue("PT3S") Duration switchStatusTimeout,
        @DefaultValue("lb://switch-service") String switchUrl
) {
}
