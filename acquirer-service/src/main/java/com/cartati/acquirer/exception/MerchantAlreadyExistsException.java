package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 409 {@code COMMERCANT_EXISTANT} : cet utilisateur a déjà un commerçant. */
public class MerchantAlreadyExistsException extends BusinessException {

    public MerchantAlreadyExistsException() {
        super("COMMERCANT_EXISTANT", HttpStatus.CONFLICT, "Cet utilisateur a déjà un commerçant");
    }
}
