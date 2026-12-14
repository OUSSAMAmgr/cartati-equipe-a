package com.cartati.acquirer.switching;

import java.time.Instant;
import java.util.UUID;

import com.cartati.commons.transaction.TransactionStatus;

/** Réponse de {@code POST /api/switch/refunds} (contrat switch.yaml : RefundResponse). */
public record SwitchRefundResponse(UUID refundId, UUID transactionId, Long amount, Long refundedTotal,
                                   TransactionStatus status, Instant refundedAt) {
}
