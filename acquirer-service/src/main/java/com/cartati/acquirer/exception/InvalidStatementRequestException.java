package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 400 {@code VALIDATION_ERROR} : relevé demandé sans journée lisible, ou par un ADMIN sans merchantId. */
public class InvalidStatementRequestException extends BusinessException {

    public InvalidStatementRequestException(String detail) {
        super("VALIDATION_ERROR", HttpStatus.BAD_REQUEST, detail);
    }
}
