package com.cartati.acquirer.domain;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Entrée de l'historique des statuts d'un paiement, écrite par le trigger {@code trg_payment_status_history}
 * (V6) dans la transaction de l'écriture du paiement. Lecture seule côté Java.
 */
@Entity
@Immutable
@Table(name = "payment_status_history")
public class PaymentStatusChange {

    @Id
    private Long id;

    @Column(name = "transaction_id", nullable = false)
    private UUID transactionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransactionStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "refusal_code")
    private RefusalCode refusalCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "pending_reason")
    private PendingReason pendingReason;

    @Column(name = "changed_at", nullable = false)
    private Instant changedAt;

    protected PaymentStatusChange() {
    }

    public Long getId() { return id; }
    public UUID getTransactionId() { return transactionId; }
    public TransactionStatus getStatus() { return status; }
    public RefusalCode getRefusalCode() { return refusalCode; }
    public PendingReason getPendingReason() { return pendingReason; }
    public Instant getChangedAt() { return changedAt; }
}
