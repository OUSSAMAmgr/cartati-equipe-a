package com.cartati.acquirer.switching;

/**
 * Issue d'un appel résilient au switch pour une opération après l'autorisation (capture, annulation,
 * remboursement). Ces opérations sont idempotentes de bout en bout : une issue incertaine se redemande.
 */
public sealed interface SwitchReply<T> {

    /** Réponse 2xx cohérente du switch. */
    record Success<T>(T body) implements SwitchReply<T> {
    }

    /** Pas de réponse exploitable (délai, coupure, 5xx dont 503 BANQUE_INDISPONIBLE du switch). */
    record TimedOut<T>(String reason) implements SwitchReply<T> {
    }

    /** Demande certainement pas reçue (circuit ouvert, connexion refusée, 400/401/403/429). */
    record Unavailable<T>(String reason) implements SwitchReply<T> {
    }

    /** Refus fonctionnel (404, 409, 422) avec le code du ProblemDetail, relayé au front. */
    record Rejected<T>(int httpStatus, String code) implements SwitchReply<T> {
    }
}
