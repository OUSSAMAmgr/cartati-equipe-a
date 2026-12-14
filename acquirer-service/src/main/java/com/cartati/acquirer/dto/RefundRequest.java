package com.cartati.acquirer.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Corps de {@code POST /payments/{id}/refunds} (contrat RefundRequest). refundId = Idempotency-Key. */
public record RefundRequest(
        @NotNull UUID refundId,
        @NotNull @Positive Long amount,
        @Size(max = 255) String reason
) {
}
