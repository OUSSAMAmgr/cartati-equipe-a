package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 422 {@code CARTE_INVALIDE} : le numéro de carte ne respecte pas la clé de Luhn (faute de frappe). */
public class InvalidCardException extends BusinessException {

    public InvalidCardException() {
        super("CARTE_INVALIDE", HttpStatus.UNPROCESSABLE_ENTITY, "Numéro de carte invalide");
    }
}
