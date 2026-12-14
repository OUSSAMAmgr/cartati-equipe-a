package com.cartati.acquirer.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.cartati.acquirer.domain.PaymentStatusChange;

public interface PaymentStatusChangeRepository extends JpaRepository<PaymentStatusChange, Long> {

    List<PaymentStatusChange> findByTransactionIdOrderById(UUID transactionId);
}
