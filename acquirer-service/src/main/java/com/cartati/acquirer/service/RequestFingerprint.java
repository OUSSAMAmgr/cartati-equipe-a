package com.cartati.acquirer.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;

import com.cartati.acquirer.dto.PaymentRequest;

/**
 * Empreinte SHA-256 d'une demande de paiement : même transactionId + même empreinte = doublon (réponse
 * rejouée) ; même transactionId + autre empreinte = 409 IDEMPOTENCY_CONFLICT. Calculée sur le PAN MASQUÉ :
 * un SHA-256 du PAN complet se retrouverait par force brute (BIN + 4 derniers chiffres + Luhn connus).
 */
final class RequestFingerprint {

    private RequestFingerprint() {
    }

    private static String last4(String token) {
        return token == null || token.length() < 4 ? "" : token.substring(token.length() - 4);
    }

    static String of(PaymentRequest request, String maskedPan) {
        String canonical = String.join("|",
                String.valueOf(maskedPan),
                request.card() == null ? "" : request.card().expiryMonth() + "/" + request.card().expiryYear(),
                // WALLET : 4 derniers chiffres du token et ATC (un autre QR = une autre demande) ; jamais le cryptogramme
                request.wallet() == null ? "" : "W" + last4(request.wallet().token()) + ":" + request.wallet().atc(),
                String.valueOf(request.amount()),
                request.currencyOrDefault(),
                request.channel().name(),
                request.merchantId(),
                Objects.toString(request.orderReference(), ""));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}
