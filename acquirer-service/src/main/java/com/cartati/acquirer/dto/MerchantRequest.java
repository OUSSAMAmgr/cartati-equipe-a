package com.cartati.acquirer.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Création d'un commerçant (contrat : MerchantRequest, contracts-v1.1.0 : userId UUID). */
public record MerchantRequest(
        @NotNull UUID userId,
        @NotBlank @Size(max = 120) String name,
        @NotNull @Pattern(regexp = "^[A-Z]{2}$") String country,
        @Pattern(regexp = "^[0-9]{4}$") String categoryCode
) {
}
