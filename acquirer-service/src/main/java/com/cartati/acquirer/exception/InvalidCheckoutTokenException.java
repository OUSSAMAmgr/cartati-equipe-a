package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 401 {@code JETON_SESSION_INVALIDE} : jeton de session absent ou faux. */
public class InvalidCheckoutTokenException extends BusinessException {

    public InvalidCheckoutTokenException() {
        super("JETON_SESSION_INVALIDE", HttpStatus.UNAUTHORIZED, "Jeton de session de paiement absent ou invalide");
    }
}
