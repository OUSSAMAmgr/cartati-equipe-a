package com.cartati.acquirer.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** Paiement par carte d'une session (contrat : CheckoutPayRequest). Le CVV est obligatoire (ECOMMERCE). */
public record CheckoutPayRequest(@NotNull @Valid CardData card) {

    @JsonIgnore
    @AssertTrue(message = "le CVV est obligatoire")
    public boolean isCvvPresent() {
        return card == null || card.cvv() != null;
    }
}
