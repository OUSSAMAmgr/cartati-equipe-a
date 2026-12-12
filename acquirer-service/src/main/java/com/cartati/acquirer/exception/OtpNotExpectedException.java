package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 409 {@code OTP_NON_ATTENDU} : le paiement est EN_ATTENTE, mais aucun OTP n'a été demandé. */
public class OtpNotExpectedException extends BusinessException {

    public OtpNotExpectedException() {
        super("OTP_NON_ATTENDU", HttpStatus.CONFLICT, "Aucun OTP n'est attendu pour ce paiement");
    }
}
