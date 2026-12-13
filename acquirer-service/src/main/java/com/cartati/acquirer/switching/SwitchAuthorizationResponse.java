package com.cartati.acquirer.switching;

import java.time.Instant;
import java.util.UUID;

import com.cartati.acquirer.domain.PendingReason;
import com.cartati.acquirer.domain.SwitchDecision;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;

/** Décision du switch (contrat switch.yaml : AuthorizationResponse), aussi réponse du relais OTP. */
public record SwitchAuthorizationResponse(
        UUID transactionId,
        TransactionStatus status,
        RefusalCode refusalCode,
        PendingReason pendingReason,
        String authorizationCode,
        String issuerId,
        Long amount,
        String maskedPan,
        Instant otpExpiresAt,
        Integer otpAttemptsLeft,
        Instant respondedAt
) {

    /** Décision métier ; une réponse incohérente lève IllegalArgumentException (traitée comme ambiguë). */
    public SwitchDecision toDecision() {
        return new SwitchDecision(status, refusalCode, pendingReason, authorizationCode, issuerId, otpExpiresAt,
                otpAttemptsLeft, maskedPan);
    }
}
