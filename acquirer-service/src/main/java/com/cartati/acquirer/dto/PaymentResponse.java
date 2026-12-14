package com.cartati.acquirer.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.cartati.acquirer.domain.Channel;
import com.cartati.acquirer.domain.PendingReason;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Paiement renvoyé au front (contrat : Payment). {@code refusalCode} si et seulement si REFUSEE ;
 * {@code pendingReason} si EN_ATTENTE. Montants en centimes, PAN masqué.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PaymentResponse(
        UUID transactionId,
        String merchantId,
        String orderReference,
        long amount,
        String currency,
        Channel channel,
        TransactionStatus status,
        RefusalCode refusalCode,
        PendingReason pendingReason,
        String authorizationCode,
        String maskedPan,
        Instant otpExpiresAt,
        Integer otpAttemptsLeft,
        long capturedAmount,
        long refundedAmount,
        Instant createdAt,
        Instant updatedAt,
        List<StatusChangeResponse> statusHistory
) {

    /** Le même paiement avec son historique des statuts (détail de l'espace commerçant, absent des listes). */
    public PaymentResponse withHistory(List<StatusChangeResponse> history) {
        return new PaymentResponse(transactionId, merchantId, orderReference, amount, currency, channel, status,
                refusalCode, pendingReason, authorizationCode, maskedPan, otpExpiresAt, otpAttemptsLeft,
                capturedAmount, refundedAmount, createdAt, updatedAt, history);
    }
}
