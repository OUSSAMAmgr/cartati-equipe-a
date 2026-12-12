package com.cartati.acquirer.event;

import java.time.Instant;
import java.util.UUID;

import com.cartati.acquirer.domain.PendingReason;
import com.cartati.acquirer.domain.SwitchDecision;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;

/**
 * Message du topic {@code payment.status} (contrat events.yaml). Seuls les messages du switch
 * ({@code source: SWITCH}) concernent l'acquéreur ; champs du contrat non utilisés ici ignorés.
 */
public record PaymentStatusChanged(
        UUID eventId,
        String eventType,
        UUID transactionId,
        EventSource source,
        TransactionStatus status,
        RefusalCode refusalCode,
        PendingReason pendingReason,
        String authorizationCode,
        String issuerId,
        Instant occurredAt
) {

    public boolean hasRequiredFields() {
        return eventId != null && transactionId != null && source != null && status != null;
    }

    /** Décision du switch portée par l'événement (mêmes règles que sa réponse HTTP). */
    public SwitchDecision toDecision() {
        return new SwitchDecision(status, refusalCode, pendingReason, authorizationCode, issuerId, null, null);
    }
}
