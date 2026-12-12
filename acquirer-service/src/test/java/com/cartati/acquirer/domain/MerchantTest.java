package com.cartati.acquirer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class MerchantTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");

    @Test
    void create_assigns_a_random_non_sequential_id() {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            ids.add(Merchant.create(UUID.randomUUID(), "Boutique", "MA", null, null, NOW).getMerchantId());
        }
        assertThat(ids).hasSize(200).allMatch(id -> id.matches("^M-[A-Z2-9]{10}$"));
    }

    @Test
    void merchant_is_owned_only_by_its_user() {
        UUID owner = UUID.randomUUID();
        Merchant merchant = Merchant.create(owner, " Boutique ", "MA", "5411", null, NOW);

        assertThat(merchant.isOwnedBy(owner)).isTrue();
        assertThat(merchant.isOwnedBy(UUID.randomUUID())).isFalse();
        assertThat(merchant.isOwnedBy(null)).isFalse();
        assertThat(merchant.getName()).isEqualTo("Boutique");
    }

    @Test
    void create_requires_a_user_and_a_name() {
        assertThatThrownBy(() -> Merchant.create(null, "Boutique", "MA", null, null, NOW))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> Merchant.create(UUID.randomUUID(), " ", "MA", null, null, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
