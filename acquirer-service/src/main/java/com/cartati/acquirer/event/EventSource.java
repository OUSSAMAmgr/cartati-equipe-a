package com.cartati.acquirer.event;

/** Responsable d'un {@link PaymentStatusChanged} (contrat events.yaml) : l'acquéreur ne lit que SWITCH. */
public enum EventSource {
    SWITCH, ISSUER
}
