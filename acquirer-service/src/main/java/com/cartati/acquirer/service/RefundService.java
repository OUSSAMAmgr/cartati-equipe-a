package com.cartati.acquirer.service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.domain.Refund;
import com.cartati.acquirer.dto.RefundRequest;
import com.cartati.acquirer.dto.RefundResponse;
import com.cartati.acquirer.exception.IdempotencyConflictException;
import com.cartati.acquirer.exception.RefundExceedsCapturedException;
import com.cartati.acquirer.switching.ResilientSwitchGateway;
import com.cartati.acquirer.switching.SwitchRefundRequest;
import com.cartati.acquirer.switching.SwitchRefundResponse;
import com.cartati.acquirer.switching.SwitchReply;
import com.cartati.commons.transaction.IllegalTransitionException;
import com.cartati.commons.transaction.TransactionStatus;

/**
 * Remboursement total ou partiel d'un paiement capturé, par son commerçant, idempotent sur le refundId
 * (Idempotency-Key). Contrôle local (paiement capturé, somme ≤ capturé selon ce que A sait) puis relais au switch ;
 * l'émetteur fait foi et contrôle la somme sous son verrou (deux remboursements simultanés ne la dépassent pas).
 * Switch ou émetteur indisponible : 503, rien n'est inscrit, le même refundId peut être renvoyé.
 * <p>
 * Sans {@code @Transactional} : aucune transaction ouverte pendant l'appel au switch.
 */
@Service
public class RefundService {

    private static final int RECORD_ATTEMPTS = 3;
    private static final Logger log = LoggerFactory.getLogger(RefundService.class);

    private final MerchantService merchants;
    private final PaymentStore store;
    private final ResilientSwitchGateway gateway;

    public RefundService(MerchantService merchants, PaymentStore store, ResilientSwitchGateway gateway) {
        this.merchants = merchants;
        this.store = store;
        this.gateway = gateway;
    }

    /** @param replayed vrai si ce refundId avait déjà été remboursé (réponse rejouée) */
    public record Result(RefundResponse body, boolean replayed) {
    }

    public Result refund(UUID transactionId, RefundRequest request) {
        Payment payment = store.get(transactionId);
        merchants.requireAccessible(payment.getMerchantId(), false);
        Optional<Refund> known = store.findRefund(request.refundId());
        if (known.isPresent()) {
            return replay(known.get(), transactionId, request.amount());
        }
        if (!payment.isCaptured()) {
            throw new IllegalTransitionException(payment.getStatus(), TransactionStatus.REMBOURSEE);
        }
        if (payment.getRefundedAmount() + request.amount() > payment.getCapturedAmount()) {
            throw new RefundExceedsCapturedException(request.amount(), payment.getRefundedAmount(),
                    payment.getCapturedAmount());
        }
        SwitchReply<SwitchRefundResponse> reply = gateway.refund(
                new SwitchRefundRequest(request.refundId(), transactionId, request.amount()));
        if (!(reply instanceof SwitchReply.Success<SwitchRefundResponse> success)) {
            throw SwitchReplies.failure(reply);
        }
        Refund recorded = record(success.body(), request.reason());
        log.info("Remboursement de {} centimes ({} / {} capturés) : paiement {}", recorded.getAmount(),
                recorded.getRefundedTotal(), payment.getCapturedAmount(), recorded.getPaymentStatus());
        return new Result(RefundResponse.of(recorded), false);
    }

    /** Remboursements d'un paiement, du plus ancien au plus récent (MERCHANT propriétaire ou ADMIN). */
    public List<RefundResponse> list(UUID transactionId) {
        Payment payment = store.get(transactionId);
        merchants.requireAccessible(payment.getMerchantId(), true);
        return store.refundsOf(transactionId).stream().map(RefundResponse::of).toList();
    }

    /** Remboursements simultanés d'un même paiement : conflit de version, on réessaie sur l'état à jour. */
    private Refund record(SwitchRefundResponse confirmed, String reason) {
        for (int attempt = 1; ; attempt++) {
            try {
                return store.recordRefund(confirmed, reason);
            } catch (OptimisticLockingFailureException | DataIntegrityViolationException concurrent) {
                Optional<Refund> done = store.findRefund(confirmed.refundId());
                if (done.isPresent()) {
                    return done.get();
                }
                if (attempt == RECORD_ATTEMPTS) {
                    throw concurrent;
                }
            }
        }
    }

    private static Result replay(Refund refund, UUID transactionId, long amount) {
        if (!refund.isSameRequest(transactionId, amount)) {
            throw new IdempotencyConflictException();
        }
        log.info("Remboursement déjà effectué : réponse rejouée");
        return new Result(RefundResponse.of(refund), true);
    }
}
