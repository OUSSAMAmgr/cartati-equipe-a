package com.cartati.acquirer.web;

import java.util.Optional;
import java.util.UUID;

import org.springframework.http.ResponseEntity;

import com.cartati.acquirer.exception.TransactionIdMismatchException;
import com.cartati.commons.web.TransactionContext;

/** En-têtes communs des réponses et contrôle « un seul transactionId de A jusqu'à C ». */
final class TransactionIds {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private TransactionIds() {
    }

    /** {@code Idempotency-Key} obligatoire et égal au transactionId du corps (contrat). */
    static void requireIdempotencyKey(String header, UUID transactionId) {
        if (header == null || header.isBlank()) {
            throw new TransactionIdMismatchException("L'en-tête " + IDEMPOTENCY_KEY + " est obligatoire");
        }
        requireSame(header, IDEMPOTENCY_KEY, transactionId);
    }

    /** Un en-tête présent doit désigner le transactionId de la requête. */
    static void requireSame(String header, String headerName, UUID transactionId) {
        if (header != null && !TransactionContext.parse(header).equals(Optional.of(transactionId))) {
            throw new TransactionIdMismatchException("L'en-tête " + headerName + " doit être égal au transactionId de la requête");
        }
    }

    static <T> ResponseEntity<T> respond(int status, T body, boolean replayed, UUID transactionId) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status)
                .header(TransactionContext.HEADER, transactionId.toString());
        if (replayed) {
            builder.header(IDEMPOTENT_REPLAYED, "true");
        }
        return builder.body(body);
    }
}
