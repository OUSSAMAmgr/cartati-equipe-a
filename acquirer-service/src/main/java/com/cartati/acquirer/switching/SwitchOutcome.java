package com.cartati.acquirer.switching;

import com.cartati.acquirer.domain.SwitchDecision;

/** Issue d'un appel résilient au switch : l'acquéreur en déduit le statut du paiement. */
public sealed interface SwitchOutcome {

    /** Réponse explicite du switch : seule voie vers AUTORISEE. */
    record Decided(SwitchDecision decision) implements SwitchOutcome {
    }

    /** Pas de réponse exploitable dans le budget : la demande a peut-être été traitée → EN_ATTENTE. */
    record TimedOut(String reason) implements SwitchOutcome {
    }

    /** Demande certainement pas reçue (circuit ouvert, bulkhead plein, connexion refusée) → BANQUE_INDISPONIBLE. */
    record Unavailable(String reason) implements SwitchOutcome {
    }

    /** Refus fonctionnel du switch (4xx) avec le code de son ProblemDetail (ex. BIN_INCONNU). */
    record Rejected(int httpStatus, String code) implements SwitchOutcome {
    }
}
