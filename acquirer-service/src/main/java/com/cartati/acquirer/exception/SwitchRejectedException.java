package com.cartati.acquirer.exception;

import java.util.Objects;

import org.springframework.http.HttpStatus;

import com.cartati.commons.error.BusinessException;

/**
 * Refus fonctionnel du switch ou de l'émetteur (404, 409, 422) relayé tel quel au front avec son {@code code}
 * (ex. TRANSITION_INTERDITE, REMBOURSEMENT_EXCESSIF) : l'émetteur fait foi sur la transaction et les soldes.
 */
public class SwitchRejectedException extends BusinessException {

    public SwitchRejectedException(int httpStatus, String code) {
        super(Objects.requireNonNullElse(code, "BANQUE_INDISPONIBLE"), HttpStatus.valueOf(httpStatus),
                "Refusé par la banque : " + code);
    }
}
