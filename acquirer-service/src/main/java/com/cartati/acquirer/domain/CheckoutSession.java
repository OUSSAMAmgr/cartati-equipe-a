package com.cartati.acquirer.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Session de paiement de la boutique publique. Le commerçant (clé publiable ou JWT) l'ouvre : commerçant, montant
 * et référence sont figés, A génère le {@code transactionId}. Le client ne présente ensuite que le jeton de
 * session ({@code X-Checkout-Token}), renvoyé une seule fois et conservé seulement haché.
 */
@Entity
@Table(name = "checkout_sessions")
public class CheckoutSession {

    /** Délai pour payer après l'ouverture. */
    public static final Duration PAYMENT_WINDOW = Duration.ofMinutes(15);
    /** Délai pendant lequel la session reste consultable (écran « en attente », retour sur la page). */
    public static final Duration CONSULTATION_WINDOW = Duration.ofHours(24);

    private static final SecureRandom RANDOM = new SecureRandom();

    @Id
    @Column(name = "session_id")
    private UUID sessionId;

    @Column(name = "transaction_id", nullable = false, updatable = false)
    private UUID transactionId;

    @Column(name = "merchant_id", nullable = false, updatable = false, length = 64)
    private String merchantId;

    @Column(nullable = false, updatable = false)
    private long amount;

    @Column(nullable = false, updatable = false, length = 3)
    private String currency;

    @Column(name = "order_reference", updatable = false, length = 64)
    private String orderReference;

    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    private Long version;

    protected CheckoutSession() {
    }

    /** Session ouverte et son jeton en clair (à renvoyer une seule fois, jamais stocké ni journalisé). */
    public record Opened(CheckoutSession session, String token) {
    }

    public static Opened open(Merchant merchant, long amount, String currency, String orderReference, Instant now) {
        if (amount <= 0) {
            throw new IllegalArgumentException("montant strictement positif attendu");
        }
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        CheckoutSession session = new CheckoutSession();
        session.sessionId = UUID.randomUUID();
        session.transactionId = UUID.randomUUID();
        session.merchantId = Objects.requireNonNull(merchant, "merchant").getMerchantId();
        session.amount = amount;
        session.currency = Objects.requireNonNull(currency, "currency");
        session.orderReference = orderReference;
        session.tokenHash = hash(token);
        session.createdAt = Objects.requireNonNull(now, "now");
        session.expiresAt = now.plus(PAYMENT_WINDOW);
        return new Opened(session, token);
    }

    /** Comparaison à temps constant de l'empreinte (pas d'oracle de temps sur le jeton). */
    public boolean acceptsToken(String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(hash(candidate.trim()).getBytes(StandardCharsets.US_ASCII),
                tokenHash.getBytes(StandardCharsets.US_ASCII));
    }

    public boolean isOpenForPayment(Instant now) {
        return now.isBefore(expiresAt);
    }

    public boolean isConsultable(Instant now) {
        return now.isBefore(createdAt.plus(CONSULTATION_WINDOW));
    }

    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }

    public UUID getSessionId() { return sessionId; }
    public UUID getTransactionId() { return transactionId; }
    public String getMerchantId() { return merchantId; }
    public long getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public String getOrderReference() { return orderReference; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCreatedAt() { return createdAt; }
}
