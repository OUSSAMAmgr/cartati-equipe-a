package com.cartati.acquirer.switching;

import java.util.UUID;

/** Corps de {@code POST /api/switch/captures} (contrat switch.yaml : CaptureRequest). Montant en centimes. */
public record SwitchCaptureRequest(UUID transactionId, long amount) {
}
