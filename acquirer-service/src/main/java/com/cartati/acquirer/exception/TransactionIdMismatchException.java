package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/**
 * 400 {@code VALIDATION_ERROR} : en-tête {@code Idempotency-Key} absent, ou {@code X-Transaction-Id} /
 * {@code Idempotency-Key} différent du transactionId de la requête (transmis inchangé de A jusqu'à C).
 */
public class TransactionIdMismatchException extends BusinessException {

    public TransactionIdMismatchException(String message) {
        super("VALIDATION_ERROR", HttpStatus.BAD_REQUEST, message);
    }
}
