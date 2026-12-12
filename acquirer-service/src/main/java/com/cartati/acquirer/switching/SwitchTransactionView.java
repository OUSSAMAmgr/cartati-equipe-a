package com.cartati.acquirer.switching;

import java.util.UUID;

import com.cartati.acquirer.domain.PendingReason;
import com.cartati.acquirer.domain.SwitchDecision;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;

/** Entrée du journal du switch (contrat switch.yaml : TransactionView), lue pour un paiement EN_ATTENTE. */
public record SwitchTransactionView(
        UUID transactionId,
        TransactionStatus status,
        RefusalCode refusalCode,
        PendingReason pendingReason,
        String authorizationCode,
        String issuerId,
        Long capturedAmount,
        Long refundedAmount
) {

    public SwitchDecision toDecision() {
        return new SwitchDecision(status, refusalCode, pendingReason, authorizationCode, issuerId, null, null);
    }
}
