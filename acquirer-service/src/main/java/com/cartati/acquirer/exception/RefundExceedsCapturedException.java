package com.cartati.acquirer.exception;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/** 422 {@code REMBOURSEMENT_EXCESSIF} : la somme des remboursements dépasserait le montant capturé. */
public class RefundExceedsCapturedException extends BusinessException {

    public RefundExceedsCapturedException(long amount, long refunded, long captured) {
        super("REMBOURSEMENT_EXCESSIF", HttpStatus.UNPROCESSABLE_ENTITY, "Remboursement de " + amount
                + " centimes refusé : " + refunded + " déjà remboursés sur " + captured + " capturés");
    }
}
