package com.cartati.acquirer.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.cartati.acquirer.domain.Refund;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

    List<Refund> findByTransactionIdOrderByCreatedAt(UUID transactionId);

    /** Remboursements effectués par un commerçant sur la période (index merchant_id, created_at), en centimes. */
    @Query("SELECT COALESCE(SUM(r.amount), 0) FROM Refund r "
            + "WHERE r.merchantId = :merchantId AND r.createdAt >= :from AND r.createdAt < :to")
    long sumAmount(@Param("merchantId") String merchantId, @Param("from") Instant from, @Param("to") Instant to);
}
