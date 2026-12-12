package com.cartati.acquirer.dto;

import java.time.Instant;
import java.util.UUID;

import com.cartati.acquirer.domain.Refund;
import com.cartati.commons.transaction.TransactionStatus;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Remboursement renvoyé au front (contrat Refund). Montants en centimes. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record RefundResponse(UUID refundId, UUID transactionId, long amount, long refundedTotal,
                             TransactionStatus paymentStatus, String reason, Instant createdAt) {

    public static RefundResponse of(Refund refund) {
        return new RefundResponse(refund.getRefundId(), refund.getTransactionId(), refund.getAmount(),
                refund.getRefundedTotal(), refund.getPaymentStatus(), refund.getReason(), refund.getCreatedAt());
    }
}
