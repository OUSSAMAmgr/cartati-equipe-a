package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 404 {@code TRANSACTION_INCONNUE}. */
public class PaymentNotFoundException extends BusinessException {

    public PaymentNotFoundException() {
        super("TRANSACTION_INCONNUE", HttpStatus.NOT_FOUND, "Paiement inconnu");
    }
}
