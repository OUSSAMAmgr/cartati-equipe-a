package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 401 {@code UNAUTHENTICATED} : pas d'appelant authentifié (ne devrait pas arriver derrière le filtre JWT). */
public class UnauthenticatedException extends BusinessException {

    public UnauthenticatedException() {
        super("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED, "Authentification requise");
    }
}
