package com.cartati.acquirer.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.cartati.acquirer.domain.Merchant;

public interface MerchantRepository extends JpaRepository<Merchant, String> {

    Optional<Merchant> findByUserId(UUID userId);

    boolean existsByUserId(UUID userId);

    Optional<Merchant> findByPublishableKey(String publishableKey);
}
