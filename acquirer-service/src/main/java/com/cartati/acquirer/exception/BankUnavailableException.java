package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 503 {@code BANQUE_INDISPONIBLE} : switch injoignable pour une opération hors création de paiement (OTP). */
public class BankUnavailableException extends BusinessException {

    public BankUnavailableException() {
        super("BANQUE_INDISPONIBLE", HttpStatus.SERVICE_UNAVAILABLE, "Banque indisponible, réessayer plus tard");
    }
}
