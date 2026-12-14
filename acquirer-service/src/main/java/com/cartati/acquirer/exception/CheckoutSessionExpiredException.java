package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 410 {@code SESSION_EXPIREE} : délai de paiement dépassé, ouvrir une nouvelle session. */
public class CheckoutSessionExpiredException extends BusinessException {

    public CheckoutSessionExpiredException() {
        super("SESSION_EXPIREE", HttpStatus.GONE, "Session de paiement expirée : recommencez le paiement");
    }
}
