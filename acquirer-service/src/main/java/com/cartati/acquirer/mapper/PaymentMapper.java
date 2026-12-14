package com.cartati.acquirer.mapper;

import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.domain.PaymentStatusChange;
import com.cartati.acquirer.domain.PendingReason;
import com.cartati.acquirer.dto.PaymentResponse;
import com.cartati.acquirer.dto.StatusChangeResponse;
import com.cartati.commons.transaction.TransactionStatus;

public final class PaymentMapper {

    private PaymentMapper() {
    }

    public static PaymentResponse toResponse(Payment p) {
        return new PaymentResponse(p.getTransactionId(), p.getMerchantId(), p.getOrderReference(), p.getAmount(),
                p.getCurrency(), p.getChannel(), p.getStatus(), p.getRefusalCode(),
                p.getStatus() == TransactionStatus.EN_ATTENTE && p.getPendingReason() == null
                        ? PendingReason.ISSUER_TIMEOUT : p.getPendingReason(),
                p.getAuthorizationCode(), p.getMaskedPan(), p.getOtpExpiresAt(), p.getOtpAttemptsLeft(),
                p.getCapturedAmount(), p.getRefundedAmount(), p.getCreatedAt(), p.getUpdatedAt(), null);
    }

    public static StatusChangeResponse toResponse(PaymentStatusChange change) {
        return new StatusChangeResponse(change.getStatus(), change.getRefusalCode(), change.getPendingReason(),
                change.getChangedAt());
    }

    /**
     * Statut HTTP du POST /payments (contrat) : 201 pour une décision (AUTORISEE, REFUSEE) ou un OTP à saisir ;
     * 202 quand aucune réponse définitive n'est connue (EN_ATTENTE ISSUER_TIMEOUT ou demande encore en vol).
     */
    public static int creationStatus(Payment p) {
        return p.getStatus() == TransactionStatus.EN_ATTENTE && !p.isAwaitingOtp() ? 202 : 201;
    }
}
