package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 422 {@code MONTANT_SUPERIEUR_AUTORISE} : capture d'un montant supérieur au montant autorisé. */
public class AmountAboveAuthorizedException extends BusinessException {

    public AmountAboveAuthorizedException(long amount, long authorized) {
        super("MONTANT_SUPERIEUR_AUTORISE", HttpStatus.UNPROCESSABLE_ENTITY,
                "Capture de " + amount + " centimes refusée : " + authorized + " centimes autorisés");
    }
}
