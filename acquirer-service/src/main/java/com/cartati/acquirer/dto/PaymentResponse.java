package com.cartati.acquirer.dto;

import java.time.Instant;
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
        Instant updatedAt
) {
}
