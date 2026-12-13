package com.cartati.acquirer.dto;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Session de paiement (contrat : CheckoutSession). {@code checkoutToken} n'est présent qu'à la création ;
 * {@code payment} dès que le client a payé.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record CheckoutSessionResponse(
        UUID sessionId,
        UUID transactionId,
        String merchantId,
        String merchantName,
        long amount,
        String currency,
        String orderReference,
        String checkoutToken,
        Instant expiresAt,
        Instant createdAt,
        PaymentResponse payment
) {
}
