package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 401 {@code CLE_MARCHAND_INVALIDE} : clé publiable inconnue. */
public class InvalidMerchantKeyException extends BusinessException {

    public InvalidMerchantKeyException() {
        super("CLE_MARCHAND_INVALIDE", HttpStatus.UNAUTHORIZED, "Clé publiable du commerçant inconnue");
    }
}
