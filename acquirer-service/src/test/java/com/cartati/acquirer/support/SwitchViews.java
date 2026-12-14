package com.cartati.acquirer.support;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;

import java.util.UUID;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;

/** Réponses du journal du switch ({@code GET /api/switch/transactions/{id}}, contrat TransactionView). */
public final class SwitchViews {

    private SwitchViews() {
    }

    public static ResponseDefinitionBuilder view(UUID id, String fields) {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/json").withBody(body(id, fields, 0));
    }

    /** Entrée capturée de {@code captured} centimes (et remboursée de {@code refunded}). */
    public static ResponseDefinitionBuilder captured(UUID id, long captured, long refunded, String status) {
        return aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                .withBody(body(id, "\"status\":\"" + status + "\"", captured).replace("\"refundedAmount\":0",
                        "\"refundedAmount\":" + refunded));
    }

    public static String body(UUID id, String fields, long captured) {
        return "{\"transactionId\":\"" + id + "\",\"issuerId\":\"BANK_C\",\"merchantId\":\"M-X\",\"channel\":\"POS\","
                + "\"amount\":1250,\"capturedAmount\":" + captured + ",\"refundedAmount\":0,\"currency\":\"MAD\","
                + "\"maskedPan\":\"453210******0015\",\"createdAt\":\"2026-12-12T10:00:00Z\","
                + "\"updatedAt\":\"2026-12-12T10:00:02Z\"," + fields + "}";
    }
}
