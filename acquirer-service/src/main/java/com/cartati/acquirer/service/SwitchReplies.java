package com.cartati.acquirer.service;

import com.cartati.acquirer.exception.BankUnavailableException;
import com.cartati.acquirer.exception.SwitchRejectedException;
import com.cartati.acquirer.switching.SwitchReply;

/**
 * Échec d'une opération après l'autorisation : refus fonctionnel (404, 409, 422) relayé avec son code ; tout le
 * reste devient 503 BANQUE_INDISPONIBLE, le paiement ne change pas et l'opération peut être redemandée.
 */
final class SwitchReplies {

    private SwitchReplies() {
    }

    static RuntimeException failure(SwitchReply<?> reply) {
        return switch (reply) {
            case SwitchReply.Rejected<?> r when r.httpStatus() == 404 || r.httpStatus() == 409
                    || r.httpStatus() == 422 -> new SwitchRejectedException(r.httpStatus(), r.code());
            case SwitchReply.Success<?> s -> throw new IllegalArgumentException("pas un échec : " + s);
            default -> new BankUnavailableException();
        };
    }
}
