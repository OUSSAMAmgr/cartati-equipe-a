package com.cartati.acquirer.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.cartati.acquirer.domain.Payment;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    /**
     * Paiements EN_ATTENTE sans décision connue (timeout, ou crash entre l'inscription et la décision), inchangés
     * depuis {@code before}. Les paiements qui attendent un OTP en sont exclus : c'est au porteur d'agir.
     */
    @Query(value = "SELECT transaction_id FROM payments WHERE status = 'EN_ATTENTE' "
            + "AND (pending_reason IS NULL OR pending_reason = 'ISSUER_TIMEOUT') AND updated_at < :before "
            + "ORDER BY updated_at LIMIT :limit", nativeQuery = true)
    List<UUID> findUndecidedBefore(@Param("before") Instant before, @Param("limit") int limit);
}
