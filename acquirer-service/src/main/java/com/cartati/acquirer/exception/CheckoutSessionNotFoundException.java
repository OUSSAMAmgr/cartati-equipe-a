package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 404 {@code SESSION_INCONNUE}. */
public class CheckoutSessionNotFoundException extends BusinessException {

    public CheckoutSessionNotFoundException() {
        super("SESSION_INCONNUE", HttpStatus.NOT_FOUND, "Session de paiement inconnue");
    }
}
