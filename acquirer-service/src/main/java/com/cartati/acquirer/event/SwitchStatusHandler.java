package com.cartati.acquirer.event;

import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.domain.PendingReason;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.service.PaymentStore;
import com.cartati.commons.kafka.ProcessedEvents;
import com.cartati.commons.transaction.TransactionStatus;

/**
 * Statut publié par le switch, appliqué au paiement s'il fait avancer son état : décision finale d'un paiement
 * EN_ATTENTE, ou état du switch pour un paiement resté sans réponse (crash). Jamais de retour en arrière (un
 * événement ancien est sans effet). Idempotent par {@code eventId}, une transaction pour tout.
 */
@Service
public class SwitchStatusHandler {

    static final String CONSUMER = "acquirer-service.switch-status";

    private static final Logger log = LoggerFactory.getLogger(SwitchStatusHandler.class);

    private final ProcessedEvents processedEvents;
    private final PaymentRepository payments;
    private final PaymentStore store;

    public SwitchStatusHandler(ProcessedEvents processedEvents, PaymentRepository payments, PaymentStore store) {
        this.processedEvents = processedEvents;
        this.payments = payments;
        this.store = store;
    }

    @Transactional
    public void handle(PaymentStatusChanged event) {
        if (!processedEvents.firstDelivery(event.eventId(), CONSUMER)) {
            return;
        }
        Optional<Payment> found = payments.findById(event.transactionId());
        if (found.isEmpty() || found.get().getStatus() != TransactionStatus.EN_ATTENTE) {
            return;
        }
        Payment payment = found.get();
        if (event.status() != TransactionStatus.EN_ATTENTE) {
            Payment updated = store.recordLateDecision(payment.getTransactionId(), event.toDecision());
            log.info("Statut du switch appliqué au paiement : {} {}", updated.getStatus(),
                    updated.getRefusalCode() != null ? updated.getRefusalCode() : "");
        } else if (payment.getPendingReason() == null) {
            if (event.pendingReason() == PendingReason.OTP_REQUIRED) {
                store.recordLateDecision(payment.getTransactionId(), event.toDecision());
            } else {
                store.recordSwitchTimeout(payment.getTransactionId(), null, true);
            }
        }
    }
}
