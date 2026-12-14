package com.cartati.acquirer.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cartati.acquirer.domain.Merchant;
import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.dto.DailyStatement;
import com.cartati.acquirer.dto.StatusTotal;
import com.cartati.acquirer.exception.ForbiddenOperationException;
import com.cartati.acquirer.exception.InvalidStatementRequestException;
import com.cartati.acquirer.repository.MerchantRepository;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.repository.PaymentRepository.StatusSums;
import com.cartati.acquirer.repository.RefundRepository;
import com.cartati.acquirer.security.CurrentCaller;
import com.cartati.commons.transaction.TransactionStatus;

/**
 * Relevé journalier d'un commerçant pour une journée UTC [00:00, 24:00[ : nombre et montant des paiements créés
 * ce jour-là par statut (les 6 statuts, même à zéro), remboursements effectués ce jour-là, net = capturé des
 * paiements du jour − remboursé du jour. MERCHANT : son commerçant (merchantId ignoré) ; ADMIN : merchantId
 * obligatoire. Sommes faites par la base, en centimes (BIGINT), jamais en flottant.
 */
@Service
@Transactional(readOnly = true)
public class StatementService {

    static final String CSV_HEADER = "transactionId;createdAt;status;amount;refundedAmount;maskedPan";

    private final MerchantRepository merchants;
    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final CurrentCaller caller;
    private final Clock clock;

    public StatementService(MerchantRepository merchants, PaymentRepository payments, RefundRepository refunds,
                            CurrentCaller caller, Clock clock) {
        this.merchants = merchants;
        this.payments = payments;
        this.refunds = refunds;
        this.caller = caller;
        this.clock = clock;
    }

    /** Commerçant et journée demandés, contrôlés. */
    public record Period(String merchantId, LocalDate date, Instant from, Instant to) {
    }

    public Period period(String date, String merchantId) {
        LocalDate day = parse(date);
        String target;
        if (caller.isAdmin()) {
            if (merchantId == null || merchantId.isBlank()) {
                throw new InvalidStatementRequestException("merchantId est obligatoire pour un administrateur");
            }
            target = merchantId;
        } else {
            target = merchants.findByUserId(caller.userIdOrNull()).map(Merchant::getMerchantId)
                    .orElseThrow(() -> new ForbiddenOperationException("Aucun commerçant pour cet utilisateur"));
        }
        Instant from = day.atStartOfDay(ZoneOffset.UTC).toInstant();
        return new Period(target, day, from, day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
    }

    public DailyStatement daily(Period period) {
        Map<TransactionStatus, StatusSums> sums = payments.sumByStatus(period.merchantId(), period.from(), period.to())
                .stream().collect(Collectors.toMap(StatusSums::getStatus, Function.identity()));
        List<StatusTotal> totals = Arrays.stream(TransactionStatus.values())
                .map(status -> {
                    StatusSums s = sums.get(status);
                    return s == null ? new StatusTotal(status, 0, 0) : new StatusTotal(status, s.getCount(), s.getAmount());
                })
                .toList();
        long captured = sums.values().stream().mapToLong(StatusSums::getCaptured).sum();
        long refunded = refunds.sumAmount(period.merchantId(), period.from(), period.to());
        return new DailyStatement(period.merchantId(), period.date(), "MAD", totals, refunded,
                Math.subtractExact(captured, refunded), clock.instant());
    }

    /** Export CSV : une ligne par paiement du jour (montants en centimes, PAN masqué). */
    public String csv(Period period) {
        StringBuilder csv = new StringBuilder(CSV_HEADER).append('\n');
        for (Payment p : payments.findByMerchantIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAt(
                period.merchantId(), period.from(), period.to())) {
            csv.append(p.getTransactionId()).append(';').append(p.getCreatedAt()).append(';').append(p.getStatus())
                    .append(';').append(p.getAmount()).append(';').append(p.getRefundedAmount()).append(';')
                    .append(p.getMaskedPan() == null ? "" : p.getMaskedPan()).append('\n');
        }
        return csv.toString();
    }

    private static LocalDate parse(String date) {
        if (date == null || date.isBlank()) {
            throw new InvalidStatementRequestException("Le paramètre date (AAAA-MM-JJ) est obligatoire");
        }
        try {
            return LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            throw new InvalidStatementRequestException("date illisible (AAAA-MM-JJ attendu) : " + date);
        }
    }
}
