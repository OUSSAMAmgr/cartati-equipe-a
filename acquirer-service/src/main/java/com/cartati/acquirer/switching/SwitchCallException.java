package com.cartati.acquirer.switching;

/**
 * Échec d'un appel au switch, classé selon ce que l'acquéreur sait de la demande :
 * <ul>
 *   <li>{@link Kind#NOT_DELIVERED} : certainement pas reçue (connexion refusée, aucune instance, 400/401/403/429)
 *       → REFUSEE BANQUE_INDISPONIBLE ;</li>
 *   <li>{@link Kind#AMBIGUOUS} : peut-être traitée (délai de lecture dépassé, connexion coupée, 5xx, réponse
 *       illisible) → EN_ATTENTE ISSUER_TIMEOUT, jamais AUTORISEE ;</li>
 *   <li>{@link Kind#REJECTED} : refus fonctionnel du switch (ex. 422 BIN_INCONNU, 409 OTP_NON_ATTENDU, 404),
 *       switch sain : ignoré par le circuit breaker.</li>
 * </ul>
 */
public class SwitchCallException extends RuntimeException {

    public enum Kind { NOT_DELIVERED, AMBIGUOUS, REJECTED }

    private final Kind kind;
    private final int httpStatus;
    private final String code;

    SwitchCallException(Kind kind, int httpStatus, String code, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.httpStatus = httpStatus;
        this.code = code;
    }

    public Kind kind() {
        return kind;
    }

    public int httpStatus() {
        return httpStatus;
    }

    /** {@code code} du ProblemDetail du switch (ex. BIN_INCONNU), ou null. */
    public String code() {
        return code;
    }

    /** Erreur technique du switch, comptée par le circuit breaker (un REJECTED ne l'est pas). */
    public boolean isSwitchFailure() {
        return kind != Kind.REJECTED;
    }
}
