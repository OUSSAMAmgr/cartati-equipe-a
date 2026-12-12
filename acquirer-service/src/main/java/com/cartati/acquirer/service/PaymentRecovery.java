package com.cartati.acquirer.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import com.cartati.acquirer.config.RecoveryProperties;
import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.domain.PendingReason;
import com.cartati.acquirer.domain.SwitchDecision;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.switching.ResilientSwitchGateway;
import com.cartati.acquirer.switching.SwitchOutcome;
import com.cartati.commons.transaction.IllegalTransitionException;
import com.cartati.commons.transaction.TransactionStatus;
import com.cartati.commons.web.TransactionContext;

/**
 * Récupération des paiements EN_ATTENTE sans décision (timeout vers le switch, crash entre l'inscription et la
 * décision) : le journal du switch est relu. Filet de sécurité de l'événement {@code payment.status}, qui suffit
 * quand Kafka fonctionne.
 * <ul>
 *   <li>décision dans le journal : appliquée (seule une décision explicite rend un paiement AUTORISEE) ;</li>
 *   <li>switch encore sans décision (reversal en cours) : rien ne change ;</li>
 *   <li>paiement inconnu du switch depuis {@code giveUpAfter} : la demande ne l'a jamais atteint → REFUSEE
 *       BANQUE_INDISPONIBLE (aucune autorisation n'a pu être posée chez l'émetteur) ;</li>
 *   <li>switch muet ou injoignable : on réessaiera au passage suivant.</li>
 * </ul>
 * Sans {@code @Transactional} : aucune transaction ouverte pendant l'appel au switch (écritures courtes de
 * {@link PaymentStore}).
 */
@Service
public class PaymentRecovery {

    private static final Logger log = LoggerFactory.getLogger(PaymentRecovery.class);

    private final PaymentRepository repository;
    private final PaymentStore store;
    private final ResilientSwitchGateway gateway;
    private final RecoveryProperties settings;
    private final Clock clock;

    public PaymentRecovery(PaymentRepository repository, PaymentStore store, ResilientSwitchGateway gateway,
                           RecoveryProperties settings, Clock clock) {
        this.repository = repository;
        this.store = store;
        this.gateway = gateway;
        this.settings = settings;
        this.clock = clock;
    }

    /** @return nombre de paiements dont l'état a changé */
    public int recoverBatch() {
        List<UUID> undecided = repository.findUndecidedBefore(clock.instant().minus(settings.minAge()),
                settings.batchSize());
        int changed = 0;
        for (UUID id : undecided) {
            try (TransactionContext.Scope ignored = TransactionContext.open(id)) {
                if (recover(id)) {
                    changed++;
                }
            }
        }
        return changed;
    }

    /** @return vrai si le paiement a changé d'état */
    public boolean recover(UUID transactionId) {
        Payment payment = store.get(transactionId);
        if (payment.getStatus() != TransactionStatus.EN_ATTENTE || payment.isAwaitingOtp()) {
            return false;
        }
        SwitchOutcome outcome = gateway.transaction(transactionId);
        try {
            Payment recovered = switch (outcome) {
                case SwitchOutcome.Decided decided -> applyJournal(payment, decided.decision());
                case SwitchOutcome.Rejected rejected when rejected.httpStatus() == 404 -> giveUpIfTooOld(payment);
                default -> null;
            };
            if (recovered != null) {
                log.info("Paiement récupéré : {} {}", recovered.getStatus(),
                        recovered.getRefusalCode() != null ? recovered.getRefusalCode() : "");
            }
            return recovered != null;
        } catch (IllegalTransitionException | OptimisticLockingFailureException concurrent) {
            // Décision enregistrée entre-temps (événement du switch, écran « en attente »)
            return false;
        }
    }

    private Payment applyJournal(Payment payment, SwitchDecision decision) {
        if (!decision.isPending()) {
            return store.recordLateDecision(payment.getTransactionId(), decision);
        }
        if (payment.getPendingReason() != null) {
            return null;
        }
        // Crash avant la décision : on apprend au moins où en est le switch (OTP demandé, ou toujours sans réponse)
        return decision.pendingReason() == PendingReason.OTP_REQUIRED
                ? store.recordLateDecision(payment.getTransactionId(), decision)
                : store.recordSwitchTimeout(payment.getTransactionId(), null, true);
    }

    private Payment giveUpIfTooOld(Payment payment) {
        Instant limit = clock.instant().minus(settings.giveUpAfter());
        if (payment.getCreatedAt().isAfter(limit)) {
            return null;
        }
        log.warn("Paiement inconnu du switch depuis plus de {} : jamais transmis, refusé", settings.giveUpAfter());
        return store.recordNeverDelivered(payment.getTransactionId());
    }
}
