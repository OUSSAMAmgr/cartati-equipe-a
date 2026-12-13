package com.cartati.acquirer.service;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.domain.PaymentStatusChange;
import com.cartati.acquirer.domain.Refund;
import com.cartati.acquirer.repository.RefundRepository;
import com.cartati.acquirer.switching.SwitchRefundResponse;
import com.cartati.acquirer.domain.SwitchDecision;
import com.cartati.acquirer.dto.PaymentResponse;
import com.cartati.acquirer.exception.PaymentNotFoundException;
import com.cartati.acquirer.mapper.PaymentMapper;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.repository.PaymentStatusChangeRepository;
import com.cartati.commons.transaction.RefusalCode;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Écritures des paiements, chacune dans sa transaction courte : aucune transaction de base ne reste ouverte
 * pendant l'appel au switch (jusqu'à 10 s), le pool de connexions n'est jamais bloqué par un switch lent.
 * Les modifications concurrentes d'un même paiement sont détectées par {@code @Version}.
 */
@Service
@Transactional(readOnly = true)
public class PaymentStore {

    private final PaymentRepository repository;
    private final RefundRepository refunds;
    private final PaymentStatusChangeRepository history;
    private final ObjectMapper json;
    private final Clock clock;

    public PaymentStore(PaymentRepository repository, RefundRepository refunds, PaymentStatusChangeRepository history,
                        ObjectMapper json, Clock clock) {
        this.repository = repository;
        this.refunds = refunds;
        this.history = history;
        this.json = json;
        this.clock = clock;
    }

    /**
     * Inscrit un nouveau paiement EN_ATTENTE, validé immédiatement, AVANT l'appel au switch. Un doublon de
     * transactionId lève {@code DataIntegrityViolationException} (clé primaire) : géré par PaymentIntake.
     */
    @Transactional
    public Payment insert(Payment payment) {
        return repository.saveAndFlush(payment);
    }

    public Optional<Payment> find(UUID transactionId) {
        return repository.findById(transactionId);
    }

    public Payment get(UUID transactionId) {
        return find(transactionId).orElseThrow(PaymentNotFoundException::new);
    }

    /** Historique des statuts (trigger V6), du plus ancien au plus récent. */
    public List<PaymentStatusChange> historyOf(UUID transactionId) {
        return history.findByTransactionIdOrderById(transactionId);
    }

    /** Décision du switch ; {@code firstResponse} : c'est la réponse du POST /payments, à mémoriser. */
    @Transactional
    public Payment recordDecision(UUID transactionId, SwitchDecision decision, Long latencyMs, boolean firstResponse) {
        Payment payment = get(transactionId);
        payment.applyDecision(decision, latencyMs, clock.instant());
        return remember(payment, firstResponse);
    }

    @Transactional
    public Payment recordSwitchTimeout(UUID transactionId, Long latencyMs, boolean firstResponse) {
        Payment payment = get(transactionId);
        payment.markSwitchTimeout(latencyMs, clock.instant());
        return remember(payment, firstResponse);
    }

    @Transactional
    public Payment recordSwitchUnavailable(UUID transactionId, Long latencyMs) {
        Payment payment = get(transactionId);
        payment.refuseWithoutSwitch(RefusalCode.BANQUE_INDISPONIBLE, latencyMs, clock.instant());
        return remember(payment, true);
    }

    /**
     * Décision apprise après coup (événement du switch, relecture de son journal). Si aucune réponse n'a encore
     * été envoyée au client (crash avant la décision), c'est celle-ci qui sera rejouée à un doublon du POST.
     */
    @Transactional
    public Payment recordLateDecision(UUID transactionId, SwitchDecision decision) {
        Payment payment = get(transactionId);
        payment.applyDecision(decision, null, clock.instant());
        return remember(payment, true);
    }

    /** Demande jamais parvenue au switch (inconnue de son journal bien après le budget) : refus définitif. */
    @Transactional
    public Payment recordNeverDelivered(UUID transactionId) {
        Payment payment = get(transactionId);
        payment.refuseWithoutSwitch(RefusalCode.BANQUE_INDISPONIBLE, null, clock.instant());
        return remember(payment, true);
    }

    /** Capture confirmée par le switch. */
    @Transactional
    public Payment recordCapture(UUID transactionId, long capturedAmount) {
        Payment payment = get(transactionId);
        payment.capture(capturedAmount, clock.instant());
        return repository.saveAndFlush(payment);
    }

    /**
     * Remboursement confirmé par la banque : reporté sur le paiement et inscrit une fois (clé refundId), dans
     * une transaction. Renvoie le remboursement inscrit (celui d'une requête concurrente s'il existe déjà).
     */
    @Transactional
    public Refund recordRefund(SwitchRefundResponse confirmed, String reason) {
        Optional<Refund> known = refunds.findById(confirmed.refundId());
        if (known.isPresent()) {
            return known.get();
        }
        Payment payment = get(confirmed.transactionId());
        payment.applyRefund(confirmed.refundedTotal(), confirmed.status(), clock.instant());
        repository.saveAndFlush(payment);
        return refunds.saveAndFlush(Refund.create(confirmed.refundId(), payment, confirmed.amount(), reason,
                confirmed.refundedTotal(), payment.getStatus(), clock.instant()));
    }

    public Optional<Refund> findRefund(UUID refundId) {
        return refunds.findById(refundId);
    }

    public List<Refund> refundsOf(UUID transactionId) {
        return refunds.findByTransactionIdOrderByCreatedAt(transactionId);
    }

    /** Annulation confirmée par le switch. */
    @Transactional
    public Payment recordCancellation(UUID transactionId) {
        Payment payment = get(transactionId);
        payment.cancel(clock.instant());
        return repository.saveAndFlush(payment);
    }

    /** Demande refusée par le switch avant toute autorisation (BIN inconnu) : aucune trace n'est gardée. */
    @Transactional
    public void discard(UUID transactionId) {
        repository.deleteById(transactionId);
    }

    /** La réponse mémorisée du POST /payments (statut HTTP + corps), rejouée telle quelle à un doublon. */
    public PaymentResponse storedResponse(Payment payment) {
        try {
            return json.readValue(payment.getResponseBody(), PaymentResponse.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Réponse stockée illisible pour " + payment.getTransactionId(), e);
        }
    }

    private Payment remember(Payment payment, boolean firstResponse) {
        if (firstResponse) {
            try {
                payment.rememberResponse(PaymentMapper.creationStatus(payment),
                        json.writeValueAsString(PaymentMapper.toResponse(payment)));
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("Réponse non sérialisable", e);
            }
        }
        return payment;
    }
}
