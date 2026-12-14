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
import jakarta.persistence.Version;

import com.cartati.commons.transaction.IllegalTransitionException;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;

/**
 * Paiement, identifié par le {@code transactionId} généré côté A (clé primaire = idempotence). Il naît
 * EN_ATTENTE avant l'appel au switch ; chaque changement de statut passe par
 * {@link TransactionStatus#transitionTo} (409 TRANSITION_INTERDITE sinon). Seule une réponse explicite du switch
 * peut le rendre AUTORISEE : un timeout le laisse EN_ATTENTE (ISSUER_TIMEOUT).
 */
@Entity
@Table(name = "payments")
public class Payment {

    @Id
    @Column(name = "transaction_id")
    private UUID transactionId;

    @Column(name = "merchant_id", nullable = false, length = 64, updatable = false)
    private String merchantId;

    @Column(name = "order_reference", length = 64, updatable = false)
    private String orderReference;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private Channel channel;

    @Column(nullable = false, updatable = false)
    private long amount;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "masked_pan", length = 19, updatable = false)
    private String maskedPan;

    @Column(name = "request_hash", nullable = false, length = 64, updatable = false)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "refusal_code", length = 30)
    private RefusalCode refusalCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "pending_reason", length = 30)
    private PendingReason pendingReason;

    @Column(name = "authorization_code", length = 6)
    private String authorizationCode;

    @Column(name = "issuer_id", length = 32)
    private String issuerId;

    @Column(name = "otp_expires_at")
    private Instant otpExpiresAt;

    @Column(name = "otp_attempts_left")
    private Integer otpAttemptsLeft;

    @Column(name = "captured_amount", nullable = false)
    private long capturedAmount;

    @Column(name = "refunded_amount", nullable = false)
    private long refundedAmount;

    @Column(name = "switch_latency_ms")
    private Long switchLatencyMs;

    @Column(name = "response_http_status")
    private Integer responseHttpStatus;

    @Column(name = "response_body", columnDefinition = "TEXT")
    private String responseBody;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // Wrapper : null = entité neuve (persist, jamais merge), donc un doublon de transactionId échoue sur la clé
    @Version
    private Long version;

    protected Payment() {
    }

    /** Données retenues de la demande (jamais de PAN complet ni de CVV). */
    public record Request(
            UUID transactionId,
            String merchantId,
            String orderReference,
            Channel channel,
            long amount,
            String currency,
            String maskedPan
    ) {
    }

    /** Nouveau paiement EN_ATTENTE, inscrit avant tout appel au switch. */
    public static Payment create(Request request, String requestHash, Instant now) {
        Objects.requireNonNull(request.transactionId(), "transactionId");
        if (request.amount() <= 0) {
            throw new IllegalArgumentException("montant en centimes strictement positif");
        }
        Payment payment = new Payment();
        payment.transactionId = request.transactionId();
        payment.merchantId = Objects.requireNonNull(request.merchantId(), "merchantId");
        payment.orderReference = request.orderReference();
        payment.channel = Objects.requireNonNull(request.channel(), "channel");
        payment.amount = request.amount();
        payment.currency = Objects.requireNonNull(request.currency(), "currency");
        payment.maskedPan = request.maskedPan();
        payment.requestHash = Objects.requireNonNull(requestHash, "requestHash");
        payment.status = TransactionStatus.EN_ATTENTE;
        payment.createdAt = Objects.requireNonNull(now, "now");
        payment.updatedAt = now;
        return payment;
    }

    /** Même transactionId : la demande est-elle la même (sinon 409 IDEMPOTENCY_CONFLICT) ? */
    public boolean isSameRequest(String otherRequestHash) {
        return requestHash.equals(otherRequestHash);
    }

    /**
     * Réponse explicite du switch. EN_ATTENTE → AUTORISEE | REFUSEE | ANNULEE, ou reste EN_ATTENTE (OTP demandé,
     * OTP faux avec des essais restants, émetteur muet). Une décision arrivée après un timeout est acceptée tant
     * que le paiement est EN_ATTENTE : c'est la vraie décision.
     */
    public void applyDecision(SwitchDecision decision, Long latencyMs, Instant now) {
        if (decision.isPending()) {
            requirePending(TransactionStatus.EN_ATTENTE);
            pendingReason = decision.pendingReason();
            if (decision.pendingReason() == PendingReason.OTP_REQUIRED) {
                otpExpiresAt = decision.otpExpiresAt() != null ? decision.otpExpiresAt() : otpExpiresAt;
                otpAttemptsLeft = decision.otpAttemptsLeft() != null ? decision.otpAttemptsLeft() : otpAttemptsLeft;
            }
        } else {
            status = status.transitionTo(decision.status());
            refusalCode = decision.refusalCode();
            pendingReason = null;
            authorizationCode = decision.authorizationCode();
            otpExpiresAt = null;
            otpAttemptsLeft = null;
        }
        if (decision.issuerId() != null) {
            issuerId = decision.issuerId();
        }
        if (maskedPan == null && decision.maskedPan() != null) {
            // Paiement WALLET : A n'a reçu que le token, le switch (après détokenisation) donne le PAN masqué
            maskedPan = decision.maskedPan();
        }
        touch(latencyMs, now);
    }

    /**
     * Pas de réponse du switch dans le budget (10 s), ou réponse ambiguë : la demande a pu être traitée, on ne sait
     * pas. On reste EN_ATTENTE (jamais AUTORISEE par défaut) ; le statut sera relu auprès du switch.
     */
    public void markSwitchTimeout(Long latencyMs, Instant now) {
        requirePending(TransactionStatus.EN_ATTENTE);
        pendingReason = PendingReason.ISSUER_TIMEOUT;
        touch(latencyMs, now);
    }

    /** Le switch n'a certainement pas reçu la demande (connexion refusée, circuit ouvert) : refus immédiat. */
    public void refuseWithoutSwitch(RefusalCode code, Long latencyMs, Instant now) {
        status = status.transitionTo(TransactionStatus.REFUSEE);
        refusalCode = Objects.requireNonNull(code, "code");
        pendingReason = null;
        otpExpiresAt = null;
        otpAttemptsLeft = null;
        touch(latencyMs, now);
    }

    /** Capture confirmée par le switch : AUTORISEE → CAPTUREE pour {@code captured} centimes (≤ autorisé). */
    public void capture(long captured, Instant now) {
        if (captured <= 0 || captured > amount) {
            throw new IllegalArgumentException("montant capturé hors de ]0, " + amount + "] : " + captured);
        }
        status = status.transitionTo(TransactionStatus.CAPTUREE);
        capturedAmount = captured;
        updatedAt = now;
    }

    /** Annulation par le commerçant confirmée par le switch (provision libérée) : AUTORISEE → ANNULEE. */
    public void cancel(Instant now) {
        status = status.transitionTo(TransactionStatus.ANNULEE);
        updatedAt = now;
    }

    /**
     * Remboursement confirmé par la banque, qui fait foi : le cumul remboursé devient son total (jamais en baisse,
     * les confirmations peuvent arriver dans le désordre) et REMBOURSEE si elle l'annonce.
     */
    public void applyRefund(long refundedTotal, TransactionStatus bankStatus, Instant now) {
        if (!isCaptured()) {
            throw new IllegalTransitionException(status, TransactionStatus.REMBOURSEE);
        }
        if (refundedTotal < 0 || refundedTotal > capturedAmount) {
            throw new IllegalArgumentException("total remboursé hors de [0, " + capturedAmount + "] : " + refundedTotal);
        }
        refundedAmount = Math.max(refundedAmount, refundedTotal);
        if (bankStatus == TransactionStatus.REMBOURSEE && status == TransactionStatus.CAPTUREE) {
            status = status.transitionTo(TransactionStatus.REMBOURSEE);
        }
        updatedAt = now;
    }

    /** Vrai si le paiement a été capturé (CAPTUREE, ou REMBOURSEE ensuite). */
    public boolean isCaptured() {
        return status == TransactionStatus.CAPTUREE || status == TransactionStatus.REMBOURSEE;
    }

    /** Mémorise la PREMIÈRE réponse envoyée au client du POST /payments (rejouée ensuite aux doublons). */
    public void rememberResponse(int httpStatus, String body) {
        if (responseHttpStatus == null) {
            responseHttpStatus = httpStatus;
            responseBody = Objects.requireNonNull(body, "body");
        }
    }

    public boolean hasStoredResponse() {
        return responseHttpStatus != null;
    }

    public boolean isAwaitingOtp() {
        return status == TransactionStatus.EN_ATTENTE && pendingReason == PendingReason.OTP_REQUIRED;
    }

    /** EN_ATTENTE sans décision connue après un timeout : la décision est à relire dans le journal du switch. */
    public boolean isAwaitingSwitchDecision() {
        return status == TransactionStatus.EN_ATTENTE && pendingReason == PendingReason.ISSUER_TIMEOUT;
    }

    private void requirePending(TransactionStatus target) {
        if (status != TransactionStatus.EN_ATTENTE) {
            throw new IllegalTransitionException(status, target);
        }
    }

    private void touch(Long latencyMs, Instant now) {
        if (latencyMs != null) {
            switchLatencyMs = latencyMs;
        }
        updatedAt = now;
    }

    public UUID getTransactionId() { return transactionId; }
    public String getMerchantId() { return merchantId; }
    public String getOrderReference() { return orderReference; }
    public Channel getChannel() { return channel; }
    public long getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public String getMaskedPan() { return maskedPan; }
    public TransactionStatus getStatus() { return status; }
    public RefusalCode getRefusalCode() { return refusalCode; }
    public PendingReason getPendingReason() { return pendingReason; }
    public String getAuthorizationCode() { return authorizationCode; }
    public String getIssuerId() { return issuerId; }
    public Instant getOtpExpiresAt() { return otpExpiresAt; }
    public Integer getOtpAttemptsLeft() { return otpAttemptsLeft; }
    public long getCapturedAmount() { return capturedAmount; }
    public long getRefundedAmount() { return refundedAmount; }
    public Long getSwitchLatencyMs() { return switchLatencyMs; }
    public Integer getResponseHttpStatus() { return responseHttpStatus; }
    public String getResponseBody() { return responseBody; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
