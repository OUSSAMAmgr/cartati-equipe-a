package com.cartati.acquirer.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Ouverture d'une session de paiement (contrat : CheckoutSessionRequest). Montant en centimes. */
public record CheckoutSessionRequest(
        @NotNull @Positive Long amount,
        @Pattern(regexp = "MAD") String currency,
        @Size(max = 64) String orderReference
) {

    public String currencyOrDefault() {
        return currency == null ? PaymentRequest.DEFAULT_CURRENCY : currency;
    }
}
