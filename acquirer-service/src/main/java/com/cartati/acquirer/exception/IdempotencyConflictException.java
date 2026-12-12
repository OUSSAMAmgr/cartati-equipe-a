package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 409 {@code IDEMPOTENCY_CONFLICT} : même transactionId, mais demande différente (montant, carte, commerçant...). */
public class IdempotencyConflictException extends BusinessException {

    public IdempotencyConflictException() {
        super("IDEMPOTENCY_CONFLICT", HttpStatus.CONFLICT,
                "Ce transactionId a déjà servi pour une demande différente");
    }
}
