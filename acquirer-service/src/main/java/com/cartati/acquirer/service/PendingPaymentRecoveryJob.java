package com.cartati.acquirer.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Passage périodique de {@link PaymentRecovery} (toutes les 30 s par défaut). */
@Component
@ConditionalOnProperty(name = "cartati.acquirer.recovery.enabled", havingValue = "true", matchIfMissing = true)
public class PendingPaymentRecoveryJob {

    private static final Logger log = LoggerFactory.getLogger(PendingPaymentRecoveryJob.class);

    private final PaymentRecovery recovery;

    public PendingPaymentRecoveryJob(PaymentRecovery recovery) {
        this.recovery = recovery;
    }

    @Scheduled(fixedDelayString = "${cartati.acquirer.recovery.check-every:PT30S}",
            initialDelayString = "${cartati.acquirer.recovery.check-every:PT30S}")
    public void run() {
        try {
            int changed = recovery.recoverBatch();
            if (changed > 0) {
                log.info("{} paiement(s) EN_ATTENTE récupéré(s) auprès du switch", changed);
            }
        } catch (RuntimeException e) {
            log.warn("Récupération des paiements EN_ATTENTE interrompue : {}", e.getMessage());
        }
    }
}
