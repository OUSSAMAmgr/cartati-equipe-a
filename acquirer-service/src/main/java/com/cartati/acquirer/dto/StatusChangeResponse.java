package com.cartati.acquirer.dto;

import java.time.Instant;

import com.cartati.acquirer.domain.PendingReason;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Entrée de l'historique des statuts (contrat : StatusChange). */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record StatusChangeResponse(TransactionStatus status, RefusalCode refusalCode, PendingReason pendingReason,
                                   Instant at) {
}
