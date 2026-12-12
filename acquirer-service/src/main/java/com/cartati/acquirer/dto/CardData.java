package com.cartati.acquirer.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * Données de la carte saisies par le porteur (contrat : CardData). Le PAN et le CVV ne font que traverser
 * l'acquéreur vers le switch : jamais stockés ni journalisés, et {@link #toString()} ne les montre pas.
 */
public record CardData(
        @NotNull @Pattern(regexp = "^[0-9]{13,19}$") String pan,
        @NotNull @Min(1) @Max(12) Integer expiryMonth,
        @NotNull @Min(2000) @Max(2099) Integer expiryYear,
        @Pattern(regexp = "^[0-9]{3,4}$") String cvv
) {

    @Override
    public String toString() {
        return "CardData[pan=***, expiry=" + expiryMonth + "/" + expiryYear + ", cvv=***]";
    }
}
