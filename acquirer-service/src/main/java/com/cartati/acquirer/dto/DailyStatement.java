package com.cartati.acquirer.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Relevé journalier d'un commerçant (contrat DailyStatement). Montants en centimes ; {@code netAmount} =
 * capturé des paiements du jour − remboursements effectués ce jour-là (peut être négatif).
 */
public record DailyStatement(String merchantId, LocalDate date, String currency, List<StatusTotal> totals,
                             long refundedAmount, long netAmount, Instant generatedAt) {
}
