package com.cartati.acquirer.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.cartati.commons.transaction.TransactionStatus;

/** Remboursement confirmé par la banque, identifié par le refundId du front (Idempotency-Key). Immuable. */
@Entity
@Table(name = "refunds")
public class Refund {

    @Id
    @Column(name = "refund_id")
    private UUID refundId;

    @Column(name = "transaction_id", nullable = false, updatable = false)
    private UUID transactionId;

    @Column(name = "merchant_id", nullable = false, length = 64, updatable = false)
    private String merchantId;

    @Column(nullable = false, updatable = false)
    private long amount;

    @Column(length = 255, updatable = false)
    private String reason;

    @Column(name = "refunded_total", nullable = false, updatable = false)
    private long refundedTotal;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false, length = 20, updatable = false)
    private TransactionStatus paymentStatus;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Refund() {
    }

    public static Refund create(UUID refundId, Payment payment, long amount, String reason, long refundedTotal,
                                TransactionStatus paymentStatus, Instant now) {
        Refund refund = new Refund();
        refund.refundId = Objects.requireNonNull(refundId, "refundId");
        refund.transactionId = payment.getTransactionId();
        refund.merchantId = payment.getMerchantId();
        refund.amount = amount;
        refund.reason = reason;
        refund.refundedTotal = refundedTotal;
        refund.paymentStatus = Objects.requireNonNull(paymentStatus, "paymentStatus");
        refund.createdAt = Objects.requireNonNull(now, "now");
        return refund;
    }

    /** Même refundId : même demande (sinon 409 IDEMPOTENCY_CONFLICT) ? */
    public boolean isSameRequest(UUID otherTransactionId, long otherAmount) {
        return transactionId.equals(otherTransactionId) && amount == otherAmount;
    }

    public UUID getRefundId() { return refundId; }
    public UUID getTransactionId() { return transactionId; }
    public String getMerchantId() { return merchantId; }
    public long getAmount() { return amount; }
    public String getReason() { return reason; }
    public long getRefundedTotal() { return refundedTotal; }
    public TransactionStatus getPaymentStatus() { return paymentStatus; }
    public Instant getCreatedAt() { return createdAt; }
}
