package com.cartati.acquirer.domain;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * Commerçant de la banque acquéreur, lié à un utilisateur de user-service. Seul cet utilisateur (rôle
 * MERCHANT, claim {@code sub} égal à {@link #userId}) peut payer ou consulter les paiements du commerçant.
 */
@Entity
@Table(name = "merchants")
public class Merchant {

    private static final String ID_PREFIX = "M-";
    private static final char[] ID_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789".toCharArray();
    private static final int ID_LENGTH = 10;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Id
    @Column(name = "merchant_id", length = 64)
    private String merchantId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(nullable = false, length = 2)
    private String country;

    @Column(name = "category_code", length = 4)
    private String categoryCode;

    /** Clé publiable {@code pk_...} : ouvre des sessions de paiement de la boutique, rien d'autre. */
    @Column(name = "publishable_key", nullable = false, updatable = false, length = 40)
    private String publishableKey;

    @Column(name = "created_by", updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    // Wrapper : null = entité neuve (persist, jamais merge), donc un merchantId en double échoue sur la clé
    @Version
    private Long version;

    protected Merchant() {
    }

    /** Nouveau commerçant ; son identifiant {@code M-XXXXXXXXXX} est tiré au hasard (pas d'énumération). */
    public static Merchant create(UUID userId, String name, String country, String categoryCode, UUID createdBy,
                                  Instant now) {
        Merchant merchant = new Merchant();
        merchant.merchantId = newId();
        merchant.userId = Objects.requireNonNull(userId, "userId");
        merchant.name = requireText(name, "name");
        merchant.country = requireText(country, "country");
        merchant.categoryCode = categoryCode;
        merchant.publishableKey = newPublishableKey();
        merchant.createdBy = createdBy;
        merchant.createdAt = Objects.requireNonNull(now, "now");
        merchant.updatedAt = now;
        return merchant;
    }

    /** Vrai si l'utilisateur {@code userId} est celui du commerçant. */
    public boolean isOwnedBy(UUID candidate) {
        return candidate != null && userId.equals(candidate);
    }

    static String newId() {
        StringBuilder id = new StringBuilder(ID_PREFIX);
        for (int i = 0; i < ID_LENGTH; i++) {
            id.append(ID_ALPHABET[RANDOM.nextInt(ID_ALPHABET.length)]);
        }
        return id.toString();
    }

    static String newPublishableKey() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return "pk_" + HexFormat.of().formatHex(bytes);
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " obligatoire");
        }
        return value.trim();
    }

    public String getMerchantId() { return merchantId; }
    public UUID getUserId() { return userId; }
    public String getName() { return name; }
    public String getCountry() { return country; }
    public String getCategoryCode() { return categoryCode; }
    public String getPublishableKey() { return publishableKey; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
