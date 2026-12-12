package com.cartati.acquirer.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Récupération des paiements restés EN_ATTENTE sans décision (préfixe {@code cartati.acquirer.recovery}).
 *
 * @param enabled    faux : pas de passage automatique (tests : appel explicite)
 * @param checkEvery fréquence des passages
 * @param minAge     un paiement n'est relu qu'après ce délai sans changement (laisse finir la requête en cours)
 * @param giveUpAfter paiement inconnu du switch depuis ce délai : la demande ne l'a jamais atteint → REFUSEE
 *                   BANQUE_INDISPONIBLE (très au-delà du budget A→B de 10 s)
 * @param batchSize  paiements relus au plus par passage
 */
@ConfigurationProperties("cartati.acquirer.recovery")
public record RecoveryProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("PT30S") Duration checkEvery,
        @DefaultValue("PT30S") Duration minAge,
        @DefaultValue("PT2M") Duration giveUpAfter,
        @DefaultValue("50") int batchSize
) {
}
