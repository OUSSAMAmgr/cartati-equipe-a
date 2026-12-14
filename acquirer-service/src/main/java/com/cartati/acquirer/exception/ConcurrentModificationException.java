package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 409 {@code MODIFICATION_CONCURRENTE} : la ressource a changé pendant la requête (@Version). */
public class ConcurrentModificationException extends BusinessException {

    public ConcurrentModificationException(Throwable cause) {
        super("MODIFICATION_CONCURRENTE", HttpStatus.CONFLICT,
                "La ressource a été modifiée en même temps, réessayer", cause);
    }
}
