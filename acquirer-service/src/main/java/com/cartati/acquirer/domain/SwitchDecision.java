package com.cartati.acquirer.domain;

import java.time.Instant;
import java.util.Objects;

import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;

/**
 * Réponse explicite du switch (contrat switch.yaml : AuthorizationResponse), seule source d'une AUTORISEE.
 *
 * @param status            AUTORISEE, REFUSEE, ANNULEE ou EN_ATTENTE
 * @param refusalCode       présent si et seulement si REFUSEE
 * @param pendingReason     si EN_ATTENTE : OTP_REQUIRED ou ISSUER_TIMEOUT (le switch n'a pas eu de réponse de l'émetteur)
 * @param authorizationCode présent si AUTORISEE
 * @param maskedPan         PAN masqué connu du switch (paiement WALLET : A n'a que le token, CFL-82)
 */
public record SwitchDecision(
        TransactionStatus status,
        RefusalCode refusalCode,
        PendingReason pendingReason,
        String authorizationCode,
        String issuerId,
        Instant otpExpiresAt,
        Integer otpAttemptsLeft,
        String maskedPan
) {

    public SwitchDecision(TransactionStatus status, RefusalCode refusalCode, PendingReason pendingReason,
                          String authorizationCode, String issuerId, Instant otpExpiresAt, Integer otpAttemptsLeft) {
        this(status, refusalCode, pendingReason, authorizationCode, issuerId, otpExpiresAt, otpAttemptsLeft, null);
    }

    public SwitchDecision {
        Objects.requireNonNull(status, "status");
        if ((status == TransactionStatus.REFUSEE) != (refusalCode != null)) {
            throw new IllegalArgumentException("refusalCode présent si et seulement si REFUSEE");
        }
        if (status == TransactionStatus.AUTORISEE && (authorizationCode == null || authorizationCode.isBlank())) {
            throw new IllegalArgumentException("AUTORISEE sans code d'autorisation");
        }
        if (status == TransactionStatus.EN_ATTENTE && pendingReason == null) {
            // Demande encore en vol côté switch : aucune décision, comme un timeout
            pendingReason = PendingReason.ISSUER_TIMEOUT;
        }
        if (status != TransactionStatus.EN_ATTENTE) {
            pendingReason = null;
        }
        if (status == TransactionStatus.CAPTUREE || status == TransactionStatus.REMBOURSEE) {
            throw new IllegalArgumentException("décision d'autorisation inattendue : " + status);
        }
    }

    public static SwitchDecision authorized(String authorizationCode) {
        return new SwitchDecision(TransactionStatus.AUTORISEE, null, null, authorizationCode, null, null, null);
    }

    public static SwitchDecision refused(RefusalCode code) {
        return new SwitchDecision(TransactionStatus.REFUSEE, code, null, null, null, null, null);
    }

    public static SwitchDecision otpRequired(Instant otpExpiresAt, Integer otpAttemptsLeft) {
        return new SwitchDecision(TransactionStatus.EN_ATTENTE, null, PendingReason.OTP_REQUIRED, null, null,
                otpExpiresAt, otpAttemptsLeft);
    }

    public boolean isPending() {
        return status == TransactionStatus.EN_ATTENTE;
    }
}
