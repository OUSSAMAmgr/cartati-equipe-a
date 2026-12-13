package com.cartati.acquirer.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.criteria.Predicate;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cartati.acquirer.domain.Payment;
import com.cartati.acquirer.dto.PaymentPageResponse;
import com.cartati.acquirer.mapper.PaymentMapper;
import com.cartati.acquirer.repository.PaymentRepository;
import com.cartati.acquirer.security.CurrentCaller;
import com.cartati.commons.transaction.TransactionStatus;

/**
 * Liste filtrable de l'espace commerçant (CFL-81), triée par date décroissante. Un MERCHANT ne voit que ses
 * paiements (son commerçant est déduit du JWT, le filtre {@code merchantId} est ignoré) ; le back-office (ADMIN,
 * AGENT) voit tous les commerçants ou celui demandé. Index : {@code (merchant_id, created_at)} et
 * {@code (status, created_at)}.
 */
@Service
@Transactional(readOnly = true)
public class PaymentSearch {

    public static final int MAX_PAGE_SIZE = 100;

    private final PaymentRepository repository;
    private final MerchantService merchants;
    private final CurrentCaller caller;

    public PaymentSearch(PaymentRepository repository, MerchantService merchants, CurrentCaller caller) {
        this.repository = repository;
        this.merchants = merchants;
        this.caller = caller;
    }

    /** Filtres facultatifs ; {@code from} inclus, {@code to} exclu, montants en centimes inclus. */
    public record Criteria(String merchantId, TransactionStatus status, Instant from, Instant to, Long minAmount,
                           Long maxAmount) {
    }

    public PaymentPageResponse search(Criteria requested, int page, int size) {
        String merchantId = caller.isBackOffice() ? blankToNull(requested.merchantId())
                : merchants.findMine().merchantId();
        Criteria criteria = new Criteria(merchantId, requested.status(), requested.from(), requested.to(),
                requested.minAmount(), requested.maxAmount());
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.clamp(size, 1, MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "transactionId")));
        return PaymentPageResponse.of(repository.findAll(specification(criteria), pageable)
                .map(PaymentMapper::toResponse));
    }

    static Specification<Payment> specification(Criteria c) {
        return (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            if (c.merchantId() != null) {
                where.add(cb.equal(root.get("merchantId"), c.merchantId()));
            }
            if (c.status() != null) {
                where.add(cb.equal(root.get("status"), c.status()));
            }
            if (c.from() != null) {
                where.add(cb.greaterThanOrEqualTo(root.get("createdAt"), c.from()));
            }
            if (c.to() != null) {
                where.add(cb.lessThan(root.get("createdAt"), c.to()));
            }
            if (c.minAmount() != null) {
                where.add(cb.greaterThanOrEqualTo(root.get("amount"), c.minAmount()));
            }
            if (c.maxAmount() != null) {
                where.add(cb.lessThanOrEqualTo(root.get("amount"), c.maxAmount()));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
