package com.cartati.acquirer.switching;

import java.time.Instant;
import java.util.UUID;

import com.cartati.acquirer.domain.Channel;
import com.cartati.acquirer.dto.CardData;
import com.cartati.acquirer.dto.WalletData;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Demande d'autorisation envoyée au switch (contrat switch.yaml : AuthorizationRequest). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SwitchAuthorizationRequest(
        UUID transactionId,
        String acquirerId,
        String merchantId,
        String merchantName,
        String merchantCountry,
        long amount,
        String currency,
        Channel channel,
        CardData card,
        WalletData wallet,
        Instant requestedAt
) {
}
