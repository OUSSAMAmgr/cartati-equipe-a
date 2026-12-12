package com.cartati.acquirer.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.cartati.acquirer.domain.Refund;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

    List<Refund> findByTransactionIdOrderByCreatedAt(UUID transactionId);
}
