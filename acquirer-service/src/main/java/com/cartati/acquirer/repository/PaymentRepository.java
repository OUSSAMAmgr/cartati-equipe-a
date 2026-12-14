package com.cartati.acquirer.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.cartati.acquirer.domain.Payment;
import com.cartati.commons.transaction.TransactionStatus;

public interface PaymentRepository extends JpaRepository<Payment, UUID>, JpaSpecificationExecutor<Payment> {

    /**
     * Paiements EN_ATTENTE sans décision connue (timeout, ou crash entre l'inscription et la décision), inchangés
     * depuis {@code before}. Les paiements qui attendent un OTP en sont exclus : c'est au porteur d'agir.
     */
    @Query(value = "SELECT transaction_id FROM payments WHERE status = 'EN_ATTENTE' "
            + "AND (pending_reason IS NULL OR pending_reason = 'ISSUER_TIMEOUT') AND updated_at < :before "
            + "ORDER BY updated_at LIMIT :limit", nativeQuery = true)
    List<UUID> findUndecidedBefore(@Param("before") Instant before, @Param("limit") int limit);

    /** Ligne du relevé : statut, nombre, somme des montants, somme capturée (index merchant_id, created_at). */
    interface StatusSums {
        TransactionStatus getStatus();
        long getCount();
        long getAmount();
        long getCaptured();
    }

    @Query("SELECT p.status AS status, COUNT(p) AS count, COALESCE(SUM(p.amount), 0) AS amount, "
            + "COALESCE(SUM(p.capturedAmount), 0) AS captured FROM Payment p "
            + "WHERE p.merchantId = :merchantId AND p.createdAt >= :from AND p.createdAt < :to GROUP BY p.status")
    List<StatusSums> sumByStatus(@Param("merchantId") String merchantId, @Param("from") Instant from,
                                 @Param("to") Instant to);

    List<Payment> findByMerchantIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAt(
            String merchantId, Instant from, Instant to);
}
