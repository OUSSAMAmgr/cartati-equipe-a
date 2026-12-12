package com.cartati.acquirer.switching;

import java.util.UUID;

/** Corps de {@code POST /api/switch/refunds} (contrat switch.yaml : RefundRequest). Montant en centimes. */
public record SwitchRefundRequest(UUID refundId, UUID transactionId, long amount) {
}
