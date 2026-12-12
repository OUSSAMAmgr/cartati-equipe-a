package com.cartati.acquirer.service;

import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.dto.PaymentResponse;
import com.cartati.acquirer.exception.AmountAboveAuthorizedException;
import com.cartati.acquirer.exception.IdempotencyConflictException;
import com.cartati.acquirer.mapper.PaymentMapper;
import com.cartati.acquirer.switching.ResilientSwitchGateway;
import com.cartati.acquirer.switching.SwitchCaptureRequest;
import com.cartati.acquirer.switching.SwitchReply;
import com.cartati.acquirer.switching.SwitchTransactionView;
import com.cartati.commons.transaction.IllegalTransitionException;
import com.cartati.commons.transaction.TransactionStatus;

/**
 * Capture et annulation d'un paiement autorisé, par le commerçant propriétaire, relayées au switch puis à
 * l'émetteur. Idempotentes : un paiement déjà annulé, ou déjà capturé du même montant, est renvoyé sans
 * rappeler le switch. Seule la confirmation du switch change le paiement ; switch ou émetteur indisponible :
 * 503, le paiement reste AUTORISEE.
 * <p>
 * Sans {@code @Transactional} : aucune transaction ouverte pendant l'appel au switch (PaymentStore écrit).
 */
@Service
public class PaymentOperations {

    private static final Logger log = LoggerFactory.getLogger(PaymentOperations.class);

    private final MerchantService merchants;
    private final PaymentStore store;
    private final ResilientSwitchGateway gateway;

    public PaymentOperations(MerchantService merchants, PaymentStore store, ResilientSwitchGateway gateway) {
        this.merchants = merchants;
        this.store = store;
        this.gateway = gateway;
    }

    /** @param amount montant à capturer en centimes ; null = la totalité du montant autorisé */
    public PaymentResponse capture(UUID transactionId, Long amount) {
        Payment payment = store.get(transactionId);
        merchants.requireAccessible(payment.getMerchantId(), false);
        long captured = Objects.requireNonNullElse(amount, payment.getAmount());
        if (payment.isCaptured()) {
            return alreadyCaptured(payment, captured);
        }
        if (payment.getStatus() != TransactionStatus.AUTORISEE) {
            throw new IllegalTransitionException(payment.getStatus(), TransactionStatus.CAPTUREE);
        }
        if (captured > payment.getAmount()) {
            throw new AmountAboveAuthorizedException(captured, payment.getAmount());
        }
        SwitchReply<SwitchTransactionView> reply = gateway.capture(new SwitchCaptureRequest(transactionId, captured));
        if (!(reply instanceof SwitchReply.Success<SwitchTransactionView> success)) {
            throw SwitchReplies.failure(reply);
        }
        try {
            Payment recorded = store.recordCapture(transactionId, success.body().capturedAmount());
            log.info("Paiement capturé : {} centimes sur {} ({})", recorded.getCapturedAmount(), recorded.getAmount(),
                    recorded.getMaskedPan());
            return PaymentMapper.toResponse(recorded);
        } catch (IllegalTransitionException | OptimisticLockingFailureException concurrent) {
            return alreadyCaptured(store.get(transactionId), captured);
        }
    }

    public PaymentResponse cancel(UUID transactionId) {
        Payment payment = store.get(transactionId);
        merchants.requireAccessible(payment.getMerchantId(), false);
        if (payment.getStatus() == TransactionStatus.ANNULEE) {
            return PaymentMapper.toResponse(payment);
        }
        if (payment.getStatus() != TransactionStatus.AUTORISEE) {
            throw new IllegalTransitionException(payment.getStatus(), TransactionStatus.ANNULEE);
        }
        SwitchReply<SwitchTransactionView> reply = gateway.cancel(transactionId);
        if (!(reply instanceof SwitchReply.Success<SwitchTransactionView> success)) {
            throw SwitchReplies.failure(reply);
        }
        if (success.body().status() != TransactionStatus.ANNULEE) {
            log.error("Annulation : le switch répond {}", success.body().status());
            throw new IllegalTransitionException(success.body().status(), TransactionStatus.ANNULEE);
        }
        try {
            Payment recorded = store.recordCancellation(transactionId);
            log.info("Paiement annulé par le commerçant ({})", recorded.getMaskedPan());
            return PaymentMapper.toResponse(recorded);
        } catch (IllegalTransitionException | OptimisticLockingFailureException concurrent) {
            Payment current = store.get(transactionId);
            if (current.getStatus() != TransactionStatus.ANNULEE) {
                throw concurrent;
            }
            return PaymentMapper.toResponse(current);
        }
    }

    private static PaymentResponse alreadyCaptured(Payment payment, long captured) {
        if (!payment.isCaptured()) {
            throw new IllegalTransitionException(payment.getStatus(), TransactionStatus.CAPTUREE);
        }
        if (payment.getCapturedAmount() != captured) {
            throw new IdempotencyConflictException();
        }
        return PaymentMapper.toResponse(payment);
    }
}
