package com.cartati.acquirer.domain;

/**
 * Pourquoi un paiement est EN_ATTENTE : OTP_REQUIRED (le porteur doit saisir l'OTP) ou ISSUER_TIMEOUT (pas de
 * réponse à temps du switch ou de l'émetteur ; un reversal est en cours, jamais AUTORISEE par défaut).
 */
public enum PendingReason {
    OTP_REQUIRED, ISSUER_TIMEOUT
}
