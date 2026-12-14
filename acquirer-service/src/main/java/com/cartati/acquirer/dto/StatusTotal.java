package com.cartati.acquirer.dto;

import com.cartati.commons.transaction.TransactionStatus;

/** Nombre et montant (centimes) des paiements d'un statut (contrat StatusTotal). */
public record StatusTotal(TransactionStatus status, long count, long amount) {
}
