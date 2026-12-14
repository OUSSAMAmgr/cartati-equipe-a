package com.cartati.acquirer.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Commerçant (contrat : Merchant). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MerchantResponse(
        String merchantId,
        UUID userId,
        String name,
        String country,
        String categoryCode,
        String publishableKey,
        Instant createdAt
) {
}
