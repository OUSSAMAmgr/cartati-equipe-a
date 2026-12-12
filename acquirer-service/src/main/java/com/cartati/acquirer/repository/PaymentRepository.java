package com.cartati.acquirer.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.cartati.acquirer.domain.Payment;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {
}
