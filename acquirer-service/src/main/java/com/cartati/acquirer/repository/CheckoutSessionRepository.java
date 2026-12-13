package com.cartati.acquirer.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.cartati.acquirer.domain.CheckoutSession;

public interface CheckoutSessionRepository extends JpaRepository<CheckoutSession, UUID> {
}
