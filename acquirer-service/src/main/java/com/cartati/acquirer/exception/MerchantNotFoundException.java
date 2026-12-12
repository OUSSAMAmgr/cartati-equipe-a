package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 404 {@code COMMERCANT_INCONNU}. */
public class MerchantNotFoundException extends BusinessException {

    public MerchantNotFoundException() {
        super("COMMERCANT_INCONNU", HttpStatus.NOT_FOUND, "Commerçant inconnu");
    }
}
