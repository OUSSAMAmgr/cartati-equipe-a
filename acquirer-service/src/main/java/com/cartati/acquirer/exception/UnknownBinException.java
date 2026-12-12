package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 422 {@code BIN_INCONNU} : le switch ne connaît aucune banque émettrice pour ce numéro de carte. */
public class UnknownBinException extends BusinessException {

    public UnknownBinException() {
        super("BIN_INCONNU", HttpStatus.UNPROCESSABLE_ENTITY, "Aucune banque émettrice pour cette carte");
    }
}
