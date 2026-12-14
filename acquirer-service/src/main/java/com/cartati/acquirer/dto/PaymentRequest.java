package com.cartati.acquirer.dto;

import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import com.cartati.acquirer.domain.Channel;
import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * Demande de paiement du front (contrat : PaymentRequest). Montant en centimes ({@code Long} : {@code 12.5} et
 * {@code "1250"} sont refusés, 400 MALFORMED_REQUEST). Devise unique MAD (défaut). Le {@code transactionId}
 * est généré par le front à l'ouverture de la page de paiement et répété dans {@code Idempotency-Key}.
 */
public record PaymentRequest(
        @NotNull UUID transactionId,
        @NotBlank @Size(max = 64) String merchantId,
        @NotNull @Positive Long amount,
        @Pattern(regexp = "MAD") String currency,
        @NotNull Channel channel,
        @Valid CardData card,
        @Valid WalletData wallet,
        @Size(max = 64) String orderReference
) {

    public static final String DEFAULT_CURRENCY = "MAD";

    public String currencyOrDefault() {
        return currency == null ? DEFAULT_CURRENCY : currency;
    }

    /** Contrat : en WALLET (QR du portefeuille), le contenu du QR et rien d'autre (jamais de carte). */
    @JsonIgnore
    @AssertTrue(message = "le contenu du QR (wallet) est obligatoire en WALLET, et seul (pas de carte)")
    public boolean isWalletPresentWhenRequired() {
        return channel != Channel.WALLET || (wallet != null && card == null);
    }

    /** Contrat : exactement un de card (ECOMMERCE, POS) ou wallet (WALLET). */
    @JsonIgnore
    @AssertTrue(message = "la carte est obligatoire pour ce canal, et seule (pas de wallet)")
    public boolean isCardPresentWhenRequired() {
        return channel == null || channel == Channel.WALLET || (card != null && wallet == null);
    }

    /** Contrat : le CVV est obligatoire en ECOMMERCE et POS. */
    @JsonIgnore
    @AssertTrue(message = "le CVV est obligatoire pour ce canal")
    public boolean isCvvPresentWhenRequired() {
        return channel == null || card == null || channel == Channel.WALLET || card.cvv() != null;
    }
}
