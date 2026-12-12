package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 403 {@code FORBIDDEN_OPERATION} : commerçant ou paiement d'un autre commerçant. */
public class ForbiddenOperationException extends BusinessException {

    public ForbiddenOperationException(String message) {
        super("FORBIDDEN_OPERATION", HttpStatus.FORBIDDEN, message);
    }
}
